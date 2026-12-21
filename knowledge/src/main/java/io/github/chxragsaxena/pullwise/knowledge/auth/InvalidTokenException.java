package io.github.chxragsaxena.pullwise.knowledge.auth;

/** A token that is missing, malformed, wrongly signed, expired or carries bad claims. */
public class InvalidTokenException extends Exception {
  public InvalidTokenException(String message) {
    super(message);
  }
}
