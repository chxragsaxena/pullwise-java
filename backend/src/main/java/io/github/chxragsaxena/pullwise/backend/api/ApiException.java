package io.github.chxragsaxena.pullwise.backend.api;

// Thrown anywhere in a request to answer with {"error":{"code":..., "message":...}}.
public class ApiException extends RuntimeException {

  public final int status;
  public final String code;
  // Seconds for the Retry-After header, or null for none.
  public final String retryAfter;

  public ApiException(int status, String code, String message) {
    this(status, code, message, null);
  }

  public ApiException(int status, String code, String message, String retryAfter) {
    super(message);
    this.status = status;
    this.code = code;
    this.retryAfter = retryAfter;
  }
}
