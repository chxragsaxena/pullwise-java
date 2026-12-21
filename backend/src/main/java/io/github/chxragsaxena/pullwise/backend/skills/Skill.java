package io.github.chxragsaxena.pullwise.backend.skills;

import java.util.List;
import java.util.Map;

// A packaged review capability: what to check (skill.yaml) and what to teach (lessons/*.md).
public record Skill(String id, String name, int version, List<String> languages, String description,
    List<Check> checks, Map<String, String> lessons) {

  // Listed in a skill's languages, it makes the skill apply to every language.
  public static final String ANY_LANGUAGE = "*";

  public boolean appliesTo(String language) {
    return languages.contains(ANY_LANGUAGE) || languages.contains(language);
  }

  // The check with this id, or null.
  public Check check(String checkId) {
    for (Check c : checks) {
      if (c.id().equals(checkId)) {
        return c;
      }
    }
    return null;
  }

  // The Markdown text of a lesson, or null if the skill has no such lesson.
  public String lesson(String lessonId) {
    return lessons.get(lessonId);
  }
}
