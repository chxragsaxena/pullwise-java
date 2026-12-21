package io.github.chxragsaxena.pullwise.backend.ai;

// A failed AI call, such as a cut-off or unparsable answer.
public class AiException extends Exception {
  public AiException(String message) {
    super(message);
  }

  public AiException(String message, Throwable cause) {
    super(message, cause);
  }
}
