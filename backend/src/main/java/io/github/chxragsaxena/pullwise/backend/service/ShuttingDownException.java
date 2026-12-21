package io.github.chxragsaxena.pullwise.backend.service;

// The service has stopped accepting work.
public class ShuttingDownException extends RuntimeException {
  public ShuttingDownException() {
    super("service is shutting down");
  }
}
