package io.github.chxragsaxena.pullwise.backend.service;

import io.github.chxragsaxena.pullwise.backend.review.Finding;

// A finding with its lesson; lesson is null when the finding has none.
public record FindingDetail(Finding finding, Lesson lesson) {

  // Teaching material attached to a finding.
  public record Lesson(String id, String markdown) {}
}
