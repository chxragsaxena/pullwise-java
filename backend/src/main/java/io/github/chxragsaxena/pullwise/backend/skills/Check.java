package io.github.chxragsaxena.pullwise.backend.skills;

// One thing a skill looks for. kind is "deterministic" (with an analyzer) or "ai".
public record Check(String id, String title, String kind, String analyzer, int threshold, String severity, String lesson) {

  public static final String KIND_DETERMINISTIC = "deterministic";
  public static final String KIND_AI = "ai";
}
