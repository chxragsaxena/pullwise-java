package io.github.chxragsaxena.pullwise.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScopeTest {

  static Finding at(String file, int line, int endLine) {
    Finding f = new Finding();
    f.file = file;
    f.line = line;
    f.endLine = endLine;
    return f;
  }

  @Test
  void touchedLinesFollowsTheHunks() {
    String patch = "@@ -1,3 +1,4 @@\n context\n+added\n-removed\n context\n@@ -20,2 +21,2 @@\n+x";
    assertEquals(Set.of(2, 3, 21), Scope.touchedLines(patch));
  }

  @Test
  void emptyPatchIsUnknown() {
    assertNull(Scope.touchedLines(""));
    assertNull(Scope.touchedLines(" context only"));
  }

  @Test
  void findingsOutsideTheChangeAreDropped() {
    List<ChangedFile> files = List.of(new ChangedFile("a.go", "go", "@@ -1 +1,2 @@\n x\n+y", ""));
    List<Finding> findings = List.of(at("a.go", 2, 0), at("a.go", 10, 0), at("a.go", 1, 5), at("other.go", 99, 0));

    Scope.Scoped got = Scope.scopeToChanges(findings, files);

    assertEquals(3, got.kept().size());
    assertEquals(1, got.dropped());
  }
}
