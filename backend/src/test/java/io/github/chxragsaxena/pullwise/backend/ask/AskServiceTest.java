package io.github.chxragsaxena.pullwise.backend.ask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chxragsaxena.pullwise.backend.ask.AskService.Request;
import io.github.chxragsaxena.pullwise.backend.ask.AskService.Turn;
import io.github.chxragsaxena.pullwise.backend.knowledge.KnowledgeClient.Snippet;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AskServiceTest {

  @Test
  void normalizeChecksTheRepoAndQuestion() {
    assertThrows(AskService.InvalidException.class, () -> AskService.normalize(new Request("a/b", "", " ", null)));
    assertThrows(AskService.InvalidException.class, () -> AskService.normalize(new Request("nope", "", "q", null)));
    assertThrows(AskService.InvalidException.class, () -> AskService.normalize(new Request("../b", "", "q", null)));
    assertThrows(AskService.InvalidException.class,
        () -> AskService.normalize(new Request("a/b", "", "q", List.of(new Turn("system", "x")))));

    Request ok = AskService.normalize(new Request(" a/b ", null, "  why?  ", null));
    assertEquals("a/b", ok.repo());
    assertEquals("why?", ok.question());
  }

  @Test
  void normalizeKeepsTheLastSixTurns() {
    List<Turn> history = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      history.add(new Turn(i % 2 == 0 ? "user" : "assistant", "turn " + i));
    }
    Request got = AskService.normalize(new Request("a/b", "", "q", history));
    assertEquals(6, got.history().size());
    assertEquals("turn 4", got.history().get(0).content());
  }

  @Test
  void searchQueryAddsThePreviousQuestionAndAnswer() {
    Request req = new Request("a/b", "", "and the status code?",
        List.of(new Turn("user", "how is login done?"), new Turn("assistant", "In handleLogin.")));
    assertEquals("how is login done?\nIn handleLogin.\nand the status code?", AskService.searchQuery(req));
  }

  @Test
  void citationsAreKeptOnlyWhenTheyPointAtAnExcerpt() {
    AskService.Cited got = AskService.resolveCitations("Login is in auth.go [2]. Also [9]. Code items[1] stays.", 3);
    assertEquals("Login is in auth.go [2]. Also . Code items[1] stays.", got.text());
    assertEquals(List.of(2), got.numbers());
  }

  @Test
  void otherCitationStylesAreRewritten() {
    AskService.Cited got = AskService.resolveCitations("See this【1†L3-L9】.", 2);
    assertEquals("See this [1].", got.text());
    assertEquals(List.of(1), got.numbers());
  }

  @Test
  void excerptsStopAtTheBudget() {
    String big = "x".repeat(7000);
    List<Snippet> found = List.of(new Snippet("a.go", 1, 2, big, 1), new Snippet("b.go", 1, 2, big, 1));
    assertEquals(1, AskService.pickExcerpts(found).size());
  }

  @Test
  void blobUrlEscapesEachPart() {
    String url = AskService.blobUrl("o", "r", "abc", new Snippet("dir/my file.go", 3, 7, "", 1));
    assertEquals("https://github.com/o/r/blob/abc/dir/my%20file.go#L3-L7", url);
  }

  @Test
  void clipCountsCharactersNotBytes() {
    assertEquals("héé", AskService.clip("héééé", 3));
    assertTrue(AskService.validName("my.repo-1"));
    assertFalse(AskService.validName(".."));
  }
}
