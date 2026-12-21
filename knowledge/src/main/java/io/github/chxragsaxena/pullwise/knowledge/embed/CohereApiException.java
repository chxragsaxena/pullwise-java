package io.github.chxragsaxena.pullwise.knowledge.embed;

import java.time.Duration;

// An error response from Cohere, with how long it asked us to wait (if it said).
public class CohereApiException extends Exception {

  public final int status;
  public final String apiMessage;
  public final Duration retryAfter;

  public CohereApiException(int status, String apiMessage, Duration retryAfter) {
    super("cohere: " + status + ": " + apiMessage);
    this.status = status;
    this.apiMessage = apiMessage;
    this.retryAfter = retryAfter;
  }
}
