package io.github.chxragsaxena.pullwise.backend.service;

// The link is not a GitHub pull request.
public class InvalidPrUrlException extends RuntimeException {
  public InvalidPrUrlException() {
    super("not a valid GitHub pull request URL");
  }
}
