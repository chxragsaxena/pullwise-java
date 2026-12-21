package io.github.chxragsaxena.pullwise.backend.review;

import java.util.List;

// Produces deterministic findings from the changed files; severity and titles come from the skill.
public interface StaticAnalyzer {
  List<Finding> analyze(List<ChangedFile> files);
}
