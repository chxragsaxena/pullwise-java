package io.github.chxragsaxena.pullwise.backend.ai;

// A non-2xx response from Groq.
public class GroqApiException extends AiException {
  public final int status;
  public final String type;

  public GroqApiException(int status, String type, String message) {
    super("groq: " + status + " " + type + ": " + message);
    this.status = status;
    this.type = type;
  }
}
