package io.github.chxragsaxena.pullwise.backend.ai;

import java.util.List;

// Evaluates a skill's AI checks against a set of changed files.
public interface ReviewProvider {
  List<AiFinding> review(ReviewInput input) throws Exception;
}
