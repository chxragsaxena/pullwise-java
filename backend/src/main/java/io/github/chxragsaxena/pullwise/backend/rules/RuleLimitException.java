package io.github.chxragsaxena.pullwise.backend.rules;

// The user already has the maximum number of rules.
public class RuleLimitException extends RuntimeException {
  public RuleLimitException() {
    super("rule limit reached");
  }
}
