package io.github.chxragsaxena.pullwise.backend.ai;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import java.util.List;

// One skill's AI checks, applied to one review's changed files.
public record ReviewInput(Skill skill, List<Check> checks, List<ChangedFile> files, List<ContextSnippet> context) {}
