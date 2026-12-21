package io.github.chxragsaxena.pullwise.knowledge.chunk;

// A piece of a file: lines startLine to endLine (1-based, both included).
public record Chunk(String path, int startLine, int endLine, String content) {

  // The text sent for embedding: the path, then the code.
  public String text() {
    return path + "\n" + content;
  }
}
