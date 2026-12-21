package io.github.chxragsaxena.pullwise.backend.review;

// An update was refused because the review has already completed or failed.
public class ReviewFinishedException extends RuntimeException {
  public ReviewFinishedException() {
    super("review already finished");
  }
}
