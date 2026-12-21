package io.github.chxragsaxena.pullwise.backend.review;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

// One analysis run of a pull request.
public class Review {
  public String id = "";
  public Status status = Status.QUEUED;
  public String statusMessage = "";
  public Instant statusAt;
  public PullRequest pullRequest = new PullRequest();
  public Counts counts = new Counts();
  public Instant createdAt;
  // Null until the review finishes.
  public Instant completedAt;
  // Null unless the review failed.
  public ErrorInfo error;
  public List<Finding> findings = new ArrayList<>();

  // Why a review failed.
  public record ErrorInfo(String code, String message) {}
}
