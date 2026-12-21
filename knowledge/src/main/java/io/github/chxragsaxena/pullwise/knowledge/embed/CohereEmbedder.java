package io.github.chxragsaxena.pullwise.knowledge.embed;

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

// Embeds texts with Cohere's v2 Embed API.
public class CohereEmbedder implements Embedder {

  // The two models share one embedding space: documents use pro, queries use fast.
  public static final String DOCUMENT_MODEL = "embed-v5.0-pro";
  public static final String QUERY_MODEL = "embed-v5.0-fast";

  // Cohere accepts at most 96 texts in one request.
  static final int MAX_TEXTS_PER_CALL = 96;

  // Trial keys are rate limited, so a 429 is waited out and retried a few times.
  static final int MAX_RATE_LIMIT_RETRIES = 4;
  static final Duration DEFAULT_RATE_LIMIT_WAIT = Duration.ofSeconds(20);
  static final Duration MAX_RATE_LIMIT_WAIT = Duration.ofSeconds(70);

  private final String apiKey;
  private final String baseUrl;
  private final HttpClient http = HttpClient.newHttpClient();
  private final ObjectMapper json = new ObjectMapper();

  public CohereEmbedder(String apiKey) {
    this(apiKey, "https://api.cohere.com");
  }

  public CohereEmbedder(String apiKey, String baseUrl) {
    this.apiKey = apiKey;
    this.baseUrl = baseUrl;
  }

  @Override
  public List<float[]> embed(List<String> texts, Kind kind) throws Exception {
    String model = (kind == Kind.QUERY) ? QUERY_MODEL : DOCUMENT_MODEL;
    String inputType = (kind == Kind.QUERY) ? "search_query" : "search_document";

    List<float[]> vectors = new ArrayList<>();
    for (int start = 0; start < texts.size(); start += MAX_TEXTS_PER_CALL) {
      int end = Math.min(start + MAX_TEXTS_PER_CALL, texts.size());
      List<String> batch = texts.subList(start, end);

      List<float[]> got = callWithRetry(model, inputType, batch);
      if (got.size() != batch.size()) {
        throw new Exception("cohere embed: got " + got.size() + " vectors for " + batch.size() + " texts");
      }
      for (float[] v : got) {
        if (v.length != DIMENSION) {
          throw new Exception("cohere embed: got a " + v.length + "-dimension vector, want " + DIMENSION);
        }
      }
      vectors.addAll(got);
    }
    return vectors;
  }

  // Sends one batch; on a 429 waits and tries again, up to MAX_RATE_LIMIT_RETRIES times.
  List<float[]> callWithRetry(String model, String inputType, List<String> batch) throws Exception {
    int attempt = 0;
    while (true) {
      try {
        return send(model, inputType, batch);
      } catch (CohereApiException e) {
        if (e.status != 429 || attempt >= MAX_RATE_LIMIT_RETRIES) {
          throw e;
        }
        Duration wait = DEFAULT_RATE_LIMIT_WAIT;
        if (e.retryAfter != null) {
          wait = e.retryAfter.compareTo(MAX_RATE_LIMIT_WAIT) > 0 ? MAX_RATE_LIMIT_WAIT : e.retryAfter;
        }
        sleep(wait);
        attempt++;
      }
    }
  }

  // Tests override this so they don't really wait.
  protected void sleep(Duration wait) throws InterruptedException {
    Thread.sleep(wait.toMillis());
  }

  List<float[]> send(String model, String inputType, List<String> batch) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", model);
    body.put("input_type", inputType);
    body.put("texts", batch);
    body.put("embedding_types", List.of("float"));
    body.put("output_dimension", DIMENSION);

    HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v2/embed"))
        .timeout(Duration.ofSeconds(60))
        .header("Content-Type", "application/json")
        .header("Authorization", "Bearer " + apiKey)
        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
        .build();
    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

    if (response.statusCode() < 200 || response.statusCode() > 299) {
      throw new CohereApiException(response.statusCode(), errorMessage(response.body()), retryAfter(response));
    }

    List<float[]> vectors = new ArrayList<>();
    for (JsonNode row : json.readTree(response.body()).path("embeddings").path("float")) {
      float[] v = new float[row.size()];
      for (int i = 0; i < v.length; i++) {
        v[i] = (float) row.get(i).asDouble();
      }
      vectors.add(v);
    }
    return vectors;
  }

  private String errorMessage(String body) {
    try {
      return json.readTree(body).path("message").asText("");
    } catch (Exception e) {
      return "";
    }
  }

  private Duration retryAfter(HttpResponse<String> response) {
    String header = response.headers().firstValue("Retry-After").orElse("");
    try {
      double seconds = Double.parseDouble(header);
      if (seconds > 0) {
        return Duration.ofMillis((long) (seconds * 1000));
      }
    } catch (NumberFormatException e) {
      // No usable Retry-After: the default wait is used.
    }
    return null;
  }
}
