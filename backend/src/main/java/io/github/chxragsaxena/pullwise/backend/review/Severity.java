package io.github.chxragsaxena.pullwise.backend.review;

// How serious a finding is: "critical", "high", "medium" or "suggestion".
public final class Severity {
  public static final String CRITICAL = "critical";
  public static final String HIGH = "high";
  public static final String MEDIUM = "medium";
  public static final String SUGGESTION = "suggestion";

  private Severity() {}

  public static boolean isValid(String s) {
    return CRITICAL.equals(s) || HIGH.equals(s) || MEDIUM.equals(s) || SUGGESTION.equals(s);
  }
}
