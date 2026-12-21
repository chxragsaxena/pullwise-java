package io.github.chxragsaxena.pullwise.backend.rules;

import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.review.Severity;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// A user's own rules: their limits, and how they become an AI-only skill for a review.
public class RuleSkills {

  // Findings from a user's rules are stored under this skill id.
  public static final String SKILL_ID = "custom";
  public static final String SKILL_NAME = "Your standards";

  public static final int MAX_PER_USER = 20;
  public static final int MAX_TITLE = 120;
  public static final int MAX_INSTRUCTIONS = 1000;

  // Trims the text and checks the limits; throws InvalidRuleException with a message for the user.
  public static Rule validate(Rule r) {
    String title = r.title() == null ? "" : r.title().strip();
    String instructions = r.instructions() == null ? "" : r.instructions().strip();
    int titleLength = title.codePointCount(0, title.length());
    int instructionsLength = instructions.codePointCount(0, instructions.length());
    if (titleLength < 1 || titleLength > MAX_TITLE) {
      throw new InvalidRuleException("The title must be 1 to " + MAX_TITLE + " characters.");
    }
    if (instructionsLength < 1 || instructionsLength > MAX_INSTRUCTIONS) {
      throw new InvalidRuleException("The instructions must be 1 to " + MAX_INSTRUCTIONS + " characters.");
    }
    if (!Severity.isValid(r.severity())) {
      throw new InvalidRuleException("The severity must be critical, high, medium or suggestion.");
    }
    return new Rule(r.id(), title, instructions, r.severity(), r.enabled());
  }

  // The check id a rule gets inside the custom skill.
  public static String checkId(String ruleId) {
    return "rule-" + ruleId;
  }

  // Turns a review's rules into an AI-only skill, or null if there are none.
  public static Skill skill(List<Rule> rules) {
    if (rules.isEmpty()) {
      return null;
    }
    List<Check> checks = new ArrayList<>();
    Map<String, String> lessons = new HashMap<>();
    for (Rule r : rules) {
      String id = checkId(r.id());
      checks.add(new Check(id, r.title(), Check.KIND_AI, "", 0, r.severity(), id));
      lessons.put(id, "**Your rule:** " + r.instructions());
    }
    String description = "Standards written by the user. Report a finding only where the code clearly breaks one of these rules.";
    return new Skill(SKILL_ID, SKILL_NAME, 1, List.of(Skill.ANY_LANGUAGE), description, checks, lessons);
  }

  // The skill row that findings from custom rules point at in the database.
  public static Skill placeholder() {
    return new Skill(SKILL_ID, SKILL_NAME, 1, List.of(Skill.ANY_LANGUAGE), "", List.of(), Map.of());
  }
}
