package io.github.chxragsaxena.pullwise.backend.review;

// A review, finding or rule that does not exist, or that the viewer may not see.
public class NotFoundException extends RuntimeException {
  public NotFoundException(String message) {
    super(message);
  }
}
