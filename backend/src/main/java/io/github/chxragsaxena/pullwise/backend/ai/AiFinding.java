package io.github.chxragsaxena.pullwise.backend.ai;

// One issue the model reported. Line 0 means the whole file; endLine 0 means a single line.
public record AiFinding(String checkId, String file, int line, int endLine, String evidence, String found,
    String why, String improvement, double confidence) {}
