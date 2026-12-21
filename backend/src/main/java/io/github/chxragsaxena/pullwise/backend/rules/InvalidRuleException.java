package io.github.chxragsaxena.pullwise.backend.rules;

// A rule that failed validation; the message is shown to the user.
public class InvalidRuleException extends RuntimeException {
  public InvalidRuleException(String message) {
    super(message);
  }
}
