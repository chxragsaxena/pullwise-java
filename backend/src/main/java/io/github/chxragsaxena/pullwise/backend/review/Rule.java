package io.github.chxragsaxena.pullwise.backend.review;

// A standard a user wrote in plain English for the AI to check their pull requests against.
public record Rule(String id, String title, String instructions, String severity, boolean enabled) {}
