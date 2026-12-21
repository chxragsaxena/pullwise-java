package io.github.chxragsaxena.pullwise.backend.review;

import java.util.List;

// The number of findings per severity.
public class Counts {
  public int critical;
  public int high;
  public int medium;
  public int suggestion;

  public static Counts of(List<Finding> findings) {
    Counts c = new Counts();
    for (Finding f : findings) {
      switch (f.severity) {
        case Severity.CRITICAL -> c.critical++;
        case Severity.HIGH -> c.high++;
        case Severity.MEDIUM -> c.medium++;
        case Severity.SUGGESTION -> c.suggestion++;
        default -> { }
      }
    }
    return c;
  }
}
