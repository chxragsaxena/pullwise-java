package io.github.chxragsaxena.pullwise.backend.review;

import java.time.Instant;

// One status change of a review, streamed to the browser.
public record Event(Status status, String message, Instant at) {}
