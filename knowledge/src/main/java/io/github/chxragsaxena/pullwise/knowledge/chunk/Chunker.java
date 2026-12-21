package io.github.chxragsaxena.pullwise.knowledge.chunk;

import java.util.ArrayList;
import java.util.List;

// Splits source files into pieces small enough to embed.
public class Chunker {

  public static final int MAX_CHARS = 1500;
  public static final int OVERLAP_LINES = 4;
  public static final int MAX_LINE_CHARS = 2000;

  // Splits one file. An empty or blank file gives no chunks.
  public static List<Chunk> split(String path, String content) {
    if (content.isBlank()) {
      return new ArrayList<>();
    }

    String[] lines = content.replace("\r\n", "\n").split("\n", -1);
    for (int i = 0; i < lines.length; i++) {
      if (lines[i].length() > MAX_LINE_CHARS) {
        lines[i] = lines[i].substring(0, MAX_LINE_CHARS);
      }
    }

    if (path.endsWith(".go")) {
      List<Chunk> goChunks = splitGo(path, lines);
      if (!goChunks.isEmpty()) {
        return goChunks;
      }
    }
    return splitRange(path, lines, 1, lines.length);
  }

  // Go files are cut between top-level declarations, so a function stays whole.
  static List<Chunk> splitGo(String path, String[] lines) {
    List<Integer> unitStarts = new ArrayList<>();
    for (int i = 0; i < lines.length; i++) {
      if (!startsDeclaration(lines[i])) {
        continue;
      }
      if (unitStarts.isEmpty()) {
        // The first declaration also takes the package line and anything above it.
        unitStarts.add(1);
        continue;
      }
      int start = i;
      // Comments right above a declaration belong to it.
      while (start > 0 && lines[start - 1].startsWith("//")) {
        start--;
      }
      int lineNumber = start + 1;
      if (lineNumber > unitStarts.get(unitStarts.size() - 1)) {
        unitStarts.add(lineNumber);
      }
    }
    if (unitStarts.isEmpty()) {
      return new ArrayList<>();
    }

    List<Chunk> out = new ArrayList<>();
    int pendingStart = -1;
    int pendingEnd = -1;
    for (int u = 0; u < unitStarts.size(); u++) {
      int start = unitStarts.get(u);
      int end = (u + 1 < unitStarts.size()) ? unitStarts.get(u + 1) - 1 : lines.length;

      if (charsIn(lines, start, end) > MAX_CHARS) {
        // Too big on its own: flush what we have, then cut this declaration by lines.
        if (pendingStart != -1) {
          out.add(makeChunk(path, lines, pendingStart, pendingEnd));
          pendingStart = -1;
        }
        out.addAll(splitRange(path, lines, start, end));
      } else if (pendingStart != -1 && charsIn(lines, pendingStart, end) <= MAX_CHARS) {
        // Small enough to join the previous small declarations.
        pendingEnd = end;
      } else {
        if (pendingStart != -1) {
          out.add(makeChunk(path, lines, pendingStart, pendingEnd));
        }
        pendingStart = start;
        pendingEnd = end;
      }
    }
    if (pendingStart != -1) {
      out.add(makeChunk(path, lines, pendingStart, pendingEnd));
    }
    return out;
  }

  static boolean startsDeclaration(String line) {
    String[] keywords = {"func", "type", "var", "const", "import"};
    for (String keyword : keywords) {
      if (line.startsWith(keyword + " ") || line.startsWith(keyword + "(")) {
        return true;
      }
    }
    return false;
  }

  // Cuts lines start..end into chunks of at most MAX_CHARS, repeating a few lines between them.
  static List<Chunk> splitRange(String path, String[] lines, int start, int end) {
    List<Chunk> out = new ArrayList<>();
    while (start <= end) {
      // Take lines until the next one would go over MAX_CHARS (always take at least one).
      int stop = start;
      int size = 0;
      while (stop <= end) {
        size += lines[stop - 1].length() + 1;
        if (size > MAX_CHARS && stop > start) {
          break;
        }
        stop++;
      }
      int cut = stop - 1;

      // If more follows, prefer to cut at a blank line in the second half.
      if (stop <= end) {
        for (int i = cut; i > start + (cut - start) / 2; i--) {
          if (lines[i - 1].isBlank()) {
            cut = i;
            break;
          }
        }
      }

      Chunk chunk = makeChunk(path, lines, start, cut);
      if (!chunk.content().isBlank()) {
        out.add(chunk);
      }
      if (cut >= end) {
        break;
      }

      int next = cut + 1 - OVERLAP_LINES;
      if (next <= start) {
        next = cut + 1;
      }
      start = next;
    }
    return out;
  }

  static Chunk makeChunk(String path, String[] lines, int start, int end) {
    List<String> part = new ArrayList<>();
    for (int i = start; i <= end; i++) {
      part.add(lines[i - 1]);
    }
    return new Chunk(path, start, end, String.join("\n", part));
  }

  static int charsIn(String[] lines, int start, int end) {
    int total = 0;
    for (int i = start; i <= end; i++) {
      total += lines[i - 1].length() + 1;
    }
    return total;
  }
}
