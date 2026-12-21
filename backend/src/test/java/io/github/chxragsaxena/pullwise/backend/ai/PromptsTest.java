package io.github.chxragsaxena.pullwise.backend.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptsTest {

  static Skill skill() {
    Check check = new Check("naming", "Clear names", Check.KIND_AI, "", 0, "medium", "naming");
    return new Skill("go", "Go", 1, List.of("go"), "Idiomatic Go.", List.of(check), Map.of("naming", "Use clear names."));
  }

  @Test
  void promptHasSkillChecksLessonsAndDiffs() {
    ReviewInput input = new ReviewInput(skill(), skill().checks(),
        List.of(new ChangedFile("a.go", "go", "+x := 1", "")), List.of());
    String prompt = Prompts.buildPrompt(input);

    assertTrue(prompt.startsWith("# Skill: Go\nIdiomatic Go.\n"));
    assertTrue(prompt.contains("## Clear names (checkId: naming)\nUse clear names.\n"));
    assertTrue(prompt.contains("## a.go\n```diff\n+x := 1\n```\n"));
    assertFalse(prompt.contains("Related code"));
  }

  @Test
  void filesPastTheBudgetAreCountedNotSent() {
    String big = "+" + "x".repeat(30_000);
    List<ChangedFile> files = List.of(new ChangedFile("a.go", "go", big, ""), new ChangedFile("b.go", "go", big, ""),
        new ChangedFile("c.go", "go", big, ""));
    String prompt = Prompts.buildPrompt(new ReviewInput(skill(), skill().checks(), files, List.of()));

    assertTrue(prompt.contains("## a.go"));
    assertFalse(prompt.contains("## b.go"));
    assertTrue(prompt.contains("(2 more changed file(s) omitted"));
  }

  @Test
  void relatedCodeIsLabelledAsData() {
    ReviewInput input = new ReviewInput(skill(), skill().checks(), List.of(),
        List.of(new ContextSnippet("util.go", 3, 9, "func helper() {}")));
    String prompt = Prompts.buildPrompt(input);

    assertTrue(prompt.contains("# Related code elsewhere in the repository\nThis code is NOT part of the change."));
    assertTrue(prompt.contains("## util.go (lines 3-9)\n```\nfunc helper() {}\n```\n"));
  }

  @Test
  void confidenceIsClampedToZeroToOne() throws Exception {
    String json = """
        {"findings":[
          {"checkId":"a","file":"x.go","line":1,"endLine":0,"evidence":"e","found":"f","why":"w","improvement":"i","confidence":1.7},
          {"checkId":"b","file":"x.go","line":2,"endLine":0,"evidence":"e","found":"f","why":"w","improvement":"i","confidence":-3}
        ]}""";
    List<AiFinding> got = Prompts.toFindings(new ObjectMapper().readTree(json));

    assertEquals(2, got.size());
    assertEquals(1.0, got.get(0).confidence());
    assertEquals(0.0, got.get(1).confidence());
    assertEquals("a", got.get(0).checkId());
  }

  @Test
  void bundledPromptsAreLoaded() {
    assertFalse(Prompts.systemPrompt().isBlank());
    assertFalse(Prompts.askPrompt().isBlank());
  }
}
