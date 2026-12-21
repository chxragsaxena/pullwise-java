package io.github.chxragsaxena.pullwise.backend.service;

// A failure inside a static analyzer.
public class AnalysisException extends RuntimeException {
  public AnalysisException(Throwable cause) {
    super("analysis failed: " + cause.getMessage(), cause);
  }
}
