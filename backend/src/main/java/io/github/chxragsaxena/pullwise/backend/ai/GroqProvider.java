package io.github.chxragsaxena.pullwise.backend.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reviews code and answers questions through Groq's OpenAI-compatible chat API.
public class GroqProvider implements ReviewProvider, Chatter {

  public static final String DEFAULT_MODEL = "openai/gpt-oss-120b";
  public static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
  static final int CHAT_MAX_TOKENS = 1200;
  static final Duration MAX_RATE_LIMIT_WAIT = Duration.ofSeconds(30);
  static final int MAX_RATE_LIMIT_RETRIES = 2;
  static final Pattern RETRY_IN_MESSAGE = Pattern.compile("try again in ([0-9.]+)s");

  private final ObjectMapper json = new ObjectMapper();
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private final String apiKey;
  private final String model;
  private final String systemPrompt;
  private final String baseUrl;

  public GroqProvider(String apiKey, String systemPrompt) {
    this(apiKey, systemPrompt, DEFAULT_MODEL, DEFAULT_BASE_URL);
  }

  public GroqProvider(String apiKey, String systemPrompt, String model, String baseUrl) {
    this.apiKey = apiKey;
    this.systemPrompt = systemPrompt;
    this.model = model;
    this.baseUrl = baseUrl;
  }

  @Override
  public String chat(String system, List<ChatMessage> messages) throws Exception {
    List<Map<String, String>> msgs = new ArrayList<>();
    msgs.add(message("system", system));
    for (ChatMessage m : messages) {
      msgs.add(message(m.role(), m.content()));
    }

    JsonNode choice = firstChoice(send(request(msgs, CHAT_MAX_TOKENS)), "groq chat");
    String finish = choice.path("finish_reason").asText();
    // "length" means the answer hit the token cap; a cut-off answer is still useful.
    if (!finish.equals("stop") && !finish.equals("length")) {
      throw new AiException("groq chat: unexpected finish_reason \"" + finish + "\"");
    }
    String text = choice.path("message").path("content").asText().strip();
    if (text.isEmpty()) {
      throw new AiException("groq chat: the answer was empty");
    }
    return text;
  }

  @Override
  public List<AiFinding> review(ReviewInput input) throws Exception {
    if (input.checks().isEmpty()) {
      return List.of();
    }
    String where = "groq review (skill " + input.skill().id() + ")";

    Map<String, Object> body = request(
        List.of(message("system", systemPrompt), message("user", Prompts.buildPrompt(input))), Prompts.MAX_TOKENS);
    body.put("response_format", Map.of("type", "json_schema", "json_schema",
        Map.of("name", Prompts.REPORT_TOOL_NAME, "strict", true, "schema", Prompts.findingsSchema())));

    JsonNode choice = firstChoice(send(body), where);
    String finish = choice.path("finish_reason").asText();
    switch (finish) {
      case "stop" -> { }
      case "length" -> throw new AiException(where + ": response was cut off at max_tokens");
      case "content_filter" -> throw new AiException(where + ": the response was filtered");
      default -> throw new AiException(where + ": unexpected finish_reason \"" + finish + "\"");
    }

    try {
      return Prompts.toFindings(json.readTree(choice.path("message").path("content").asText()));
    } catch (Exception e) {
      throw new AiException(where + ": parse response JSON: " + e.getMessage(), e);
    }
  }

  private Map<String, Object> request(List<Map<String, String>> messages, int maxTokens) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", model);
    body.put("messages", messages);
    body.put("max_tokens", maxTokens);
    return body;
  }

  private static Map<String, String> message(String role, String content) {
    return Map.of("role", role, "content", content);
  }

  private static JsonNode firstChoice(JsonNode response, String where) throws AiException {
    JsonNode choices = response.path("choices");
    if (!choices.isArray() || choices.isEmpty()) {
      throw new AiException(where + ": response had no choices");
    }
    return choices.get(0);
  }

  // Sends the request, waiting out Groq's rate limit (429) up to two times.
  private JsonNode send(Map<String, Object> body) throws Exception {
    String data = json.writeValueAsString(body);
    for (int attempt = 0; ; attempt++) {
      HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
          .timeout(Duration.ofSeconds(60))
          .header("Content-Type", "application/json")
          .header("Authorization", "Bearer " + apiKey)
          .POST(HttpRequest.BodyPublishers.ofString(data))
          .build();
      HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
      int status = resp.statusCode();
      if (status >= 200 && status <= 299) {
        return json.readTree(resp.body());
      }

      JsonNode error = readQuietly(resp.body()).path("error");
      GroqApiException apiError = new GroqApiException(status, error.path("type").asText(), error.path("message").asText());
      if (status != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) {
        throw apiError;
      }
      Duration wait = retryDelay(resp.headers().firstValue("Retry-After").orElse(""), error.path("message").asText());
      if (wait.compareTo(MAX_RATE_LIMIT_WAIT) > 0) {
        throw apiError;
      }
      pause(wait);
    }
  }

  // Waits before a retry; tests override it to skip the wait.
  protected void pause(Duration wait) throws InterruptedException {
    Thread.sleep(wait);
  }

  private JsonNode readQuietly(String body) {
    try {
      return json.readTree(body);
    } catch (Exception e) {
      return json.createObjectNode();
    }
  }

  // How long Groq asks us to wait: the Retry-After header, else the message text, else 5 seconds.
  static Duration retryDelay(String retryAfter, String message) {
    double secs = parseSeconds(retryAfter);
    if (secs <= 0) {
      Matcher m = RETRY_IN_MESSAGE.matcher(message == null ? "" : message);
      secs = m.find() ? parseSeconds(m.group(1)) : 0;
    }
    if (secs <= 0) {
      return Duration.ofSeconds(5);
    }
    return Duration.ofMillis((long) (secs * 1000) + 250);
  }

  private static double parseSeconds(String text) {
    try {
      return Double.parseDouble(text.strip());
    } catch (Exception e) {
      return 0;
    }
  }
}
