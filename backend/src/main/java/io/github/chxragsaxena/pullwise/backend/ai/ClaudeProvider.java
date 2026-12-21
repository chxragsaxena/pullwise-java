package io.github.chxragsaxena.pullwise.backend.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;

// Reviews code through the Anthropic Messages API, using the official Java SDK.
public class ClaudeProvider implements ReviewProvider {

  public static final String DEFAULT_MODEL = "claude-opus-5-5";
  // Thinking is always on and counts toward this limit, so it is larger than Groq's.
  static final long MAX_TOKENS = 16_000;

  private final AnthropicClient client;
  private final String model;
  private final String systemPrompt;
  private final ObjectMapper json = new ObjectMapper();

  public ClaudeProvider(String apiKey, String systemPrompt) {
    this(apiKey, systemPrompt, DEFAULT_MODEL, null);
  }

  // baseUrl is null for the real API; tests point it at a local server.
  public ClaudeProvider(String apiKey, String systemPrompt, String model, String baseUrl) {
    AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(3));
    if (baseUrl != null) {
      builder.baseUrl(baseUrl);
    }
    this.client = builder.build();
    this.model = model;
    this.systemPrompt = systemPrompt;
  }

  @Override
  public List<AiFinding> review(ReviewInput input) throws Exception {
    if (input.checks().isEmpty()) {
      return List.of();
    }
    String where = "claude review (skill " + input.skill().id() + ")";

    MessageCreateParams params = MessageCreateParams.builder()
        .model(model)
        .maxTokens(MAX_TOKENS)
        .system(systemPrompt)
        .addUserMessage(Prompts.buildPrompt(input))
        .outputConfig(BetaOutputConfig.builder()
            .effort(BetaOutputConfig.Effort.HIGH)
            .format(BetaJsonOutputFormat.builder().schema(schema()).build())
            .build())
        // If a safety classifier declines, the API retries on its recommended fallback model.
        .fallbacksDefault()
        .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        .build();

    BetaMessage response;
    try {
      response = client.beta().messages().create(params);
    } catch (AnthropicServiceException e) {
      throw new AiException(where + ": " + e.getMessage() + " (status " + e.statusCode()
          + ", request " + e.requestId().orElse("unknown") + ")", e);
    }

    BetaStopReason stop = response.stopReason().orElse(null);
    if (BetaStopReason.MAX_TOKENS.equals(stop)) {
      throw new AiException(where + ": response was cut off at max_tokens");
    }
    if (BetaStopReason.REFUSAL.equals(stop)) {
      String category = response.stopDetails().flatMap(d -> d.category()).map(Object::toString).orElse("");
      throw new AiException(where + ": the model declined to respond (category \"" + category + "\")");
    }
    if (!BetaStopReason.END_TURN.equals(stop)) {
      throw new AiException(where + ": unexpected stop reason \"" + stop + "\"");
    }

    // The answer is the first text block; thinking blocks come before it.
    for (BetaContentBlock block : response.content()) {
      if (block.text().isPresent()) {
        try {
          return Prompts.toFindings(json.readTree(block.text().get().text()));
        } catch (Exception e) {
          throw new AiException(where + ": parse response JSON: " + e.getMessage(), e);
        }
      }
    }
    throw new AiException(where + ": response had no text");
  }

  // The shared findings schema, in the SDK's JSON type.
  private static BetaJsonOutputFormat.Schema schema() {
    BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
    for (Map.Entry<String, Object> entry : Prompts.findingsSchema().entrySet()) {
      schema.putAdditionalProperty(entry.getKey(), JsonValue.from(entry.getValue()));
    }
    return schema.build();
  }
}
