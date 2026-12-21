package io.github.chxragsaxena.pullwise.backend.review;

// A teaching unit: what was found, why it matters and how to improve it.
public class Finding {

  // Deterministic findings come from analyzers (confidence 1); AI findings come from an LLM.
  public static final String SOURCE_DETERMINISTIC = "deterministic";
  public static final String SOURCE_AI = "ai";

  public String id = "";
  public String skillId = "";
  public String skillName = "";
  public String checkId = "";
  public String checkTitle = "";
  public String source = "";
  public String severity = "";
  public double confidence;
  public String file = "";
  // 1-based; 0 means the whole file.
  public int line;
  // 0 when the finding is one line or the whole file.
  public int endLine;
  public String evidence = "";
  public String found = "";
  public String why = "";
  public String improvement = "";
  // Lesson id within the skill, empty if none.
  public String lesson = "";

  // Returns a problem description, or null if the finding is valid to store.
  public String validate() {
    String name = skillId + "/" + checkId;
    if (skillId.isEmpty() || checkId.isEmpty()) {
      return "finding needs a skill and check id";
    }
    if (!Severity.isValid(severity)) {
      return "finding " + name + ": invalid severity " + severity;
    }
    if (!source.equals(SOURCE_DETERMINISTIC) && !source.equals(SOURCE_AI)) {
      return "finding " + name + ": invalid source " + source;
    }
    if (confidence < 0 || confidence > 1) {
      return "finding " + name + ": confidence out of range";
    }
    if (source.equals(SOURCE_DETERMINISTIC) && confidence != 1) {
      return "finding " + name + ": deterministic findings must have confidence 1";
    }
    if (file.isEmpty()) {
      return "finding " + name + ": needs a file";
    }
    if (line < 0 || endLine < 0 || (endLine != 0 && endLine < line)) {
      return "finding " + name + ": invalid line range " + line + "-" + endLine;
    }
    if (evidence.isEmpty()) {
      return "finding " + name + ": evidence is required";
    }
    return null;
  }
}
