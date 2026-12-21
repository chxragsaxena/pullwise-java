package io.github.chxragsaxena.pullwise.knowledge.chunk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChunkerTest {

  // A function whose body is about size characters.
  static String bigFunc(String name, int size) {
    StringBuilder sb = new StringBuilder("func " + name + "() {\n");
    while (sb.length() < size) {
      sb.append("\t_ = \"padding padding padding\"\n");
    }
    return sb.append("}\n").toString();
  }

  @Test
  void emptyAndBlankFilesGiveNoChunks() {
    assertTrue(Chunker.split("a.go", "").isEmpty());
    assertTrue(Chunker.split("a.go", "   \n\t\n").isEmpty());
  }

  @Test
  void smallGoFileIsOneChunkWithTheRightLines() {
    String src = "package x\n\nimport \"fmt\"\n\nfunc A() { fmt.Println(1) }\n\nfunc B() { fmt.Println(2) }\n";
    List<Chunk> got = Chunker.split("x.go", src);
    assertEquals(1, got.size());
    assertEquals(new Chunk("x.go", 1, 8, got.get(0).content()), got.get(0));
  }

  @Test
  void goDeclarationsAreNotCutInTheMiddle() {
    String src = "package x\n\n" + bigFunc("First", 1200) + "\n" + bigFunc("Second", 1200) + "\n" + bigFunc("Third", 1200);
    List<Chunk> got = Chunker.split("x.go", src);
    assertEquals(3, got.size());
    String[] names = {"First", "Second", "Third"};
    for (int i = 0; i < 3; i++) {
      String content = got.get(i).content();
      assertTrue(content.contains("func " + names[i] + "()"));
      assertEquals(1, content.split("func ", -1).length - 1, "chunk " + i + " mixes functions");
      assertTrue(content.strip().endsWith("}"), "chunk " + i + " does not end at the closing brace");
    }
  }

  @Test
  void commentsTravelWithTheDeclarationBelowThem() {
    String src = "package x\n\n" + bigFunc("First", 1200) + "\n// Second does things.\n" + bigFunc("Second", 1200);
    List<Chunk> got = Chunker.split("x.go", src);
    assertEquals(2, got.size());
    assertTrue(got.get(1).content().startsWith("// Second does things."));
  }

  @Test
  void oversizedDeclarationIsSplitWithOverlap() {
    String src = "package x\n\n" + bigFunc("Huge", 6000);
    List<Chunk> got = Chunker.split("x.go", src);
    assertTrue(got.size() >= 3);
    for (int i = 0; i < got.size(); i++) {
      Chunk c = got.get(i);
      assertTrue(c.content().length() <= Chunker.MAX_CHARS + Chunker.MAX_LINE_CHARS);
      if (i > 0) {
        assertTrue(c.startLine() <= got.get(i - 1).endLine(), "lines were lost");
        assertTrue(c.startLine() > got.get(i - 1).startLine(), "chunk does not advance");
      }
    }
    int totalLines = src.split("\n", -1).length;
    assertTrue(got.get(got.size() - 1).endLine() >= totalLines - 1, "the tail was dropped");
  }

  @Test
  void brokenGoFileIsStillChunked() {
    List<Chunk> got = Chunker.split("broken.go", "package x\nfunc (((( {\n");
    assertEquals(1, got.size());
    assertTrue(got.get(0).content().contains("(((("));
  }

  @Test
  void nonGoFilesAreSplitAtBlankLines() {
    StringBuilder sb = new StringBuilder();
    for (int block = 0; block < 6; block++) {
      for (int i = 0; i < 9; i++) {
        sb.append("line ").append(i).append(" of block ").append(block).append(" with some padding text here\n");
      }
      sb.append("\n");
    }
    List<Chunk> got = Chunker.split("notes.py", sb.toString());
    assertTrue(got.size() >= 2);
    for (int i = 0; i < got.size() - 1; i++) {
      String[] lines = got.get(i).content().split("\n", -1);
      assertTrue(lines[lines.length - 1].isBlank(), "chunk " + i + " was cut mid-block");
    }
  }

  @Test
  void veryLongLinesAreTruncatedAndLineEndingsNormalised() {
    List<Chunk> got = Chunker.split("min.js", "x".repeat(50_000) + "\r\nsecond\r\n");
    assertFalse(got.isEmpty());
    for (Chunk c : got) {
      assertTrue(c.content().length() <= Chunker.MAX_CHARS + Chunker.MAX_LINE_CHARS);
      assertFalse(c.content().contains("\r"));
    }
  }

  @Test
  void everyLineIsCoveredAndNoChunkIsEmpty() {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 400; i++) {
      sb.append("row ").append(i).append(": some reasonably long content to force splitting\n");
    }
    Set<Integer> covered = new HashSet<>();
    for (Chunk c : Chunker.split("data.txt", sb.toString())) {
      assertFalse(c.content().isBlank());
      for (int line = c.startLine(); line <= c.endLine(); line++) {
        covered.add(line);
      }
    }
    for (int line = 1; line <= 400; line++) {
      assertTrue(covered.contains(line), "line " + line + " is in no chunk");
    }
  }

  @Test
  void textPutsThePathFirst() {
    assertEquals("pkg/a.go\nfunc A() {}", new Chunk("pkg/a.go", 1, 1, "func A() {}").text());
  }
}
