package io.github.chxragsaxena.pullwise.backend.review;

// One file touched by a pull request. Content is the file at the head commit ("" if deleted or not downloaded).
public record ChangedFile(String path, String language, String patch, String content) {}
