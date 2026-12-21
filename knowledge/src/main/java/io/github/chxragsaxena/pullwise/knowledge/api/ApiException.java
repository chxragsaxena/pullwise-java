package io.github.chxragsaxena.pullwise.knowledge.api;

// Thrown anywhere in a request to answer with {"error":{"code":..., "message":...}}.
public class ApiException extends Exception {

  public final int status;
  public final String code;

  public ApiException(int status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}
