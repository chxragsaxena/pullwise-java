package io.github.chxragsaxena.pullwise.backend.service;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Keeps only findings on lines the pull request changed.
public class Scope {

  static final Pattern HUNK_HEADER = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");

  // The result of scoping: the findings kept and how many were left out.
  public record Scoped(List<Finding> kept, int dropped) {}

  // Lines of the new file a diff adds or removes (a removal marks the line after it), or null if unknown.
  static Set<Integer> touchedLines(String patch) {
    if (patch == null || patch.isBlank()) {
      return null;
    }
    Set<Integer> touched = new HashSet<>();
    int line = 0;
    for (String l : patch.split("\n", -1)) {
      Matcher m = HUNK_HEADER.matcher(l);
      if (m.find()) {
        line = Integer.parseInt(m.group(1));
        continue;
      }
      if (line == 0 || l.isEmpty()) {
        continue;
      }
      char c = l.charAt(0);
      if (c == '+') {
        touched.add(line);
        line++;
      } else if (c == '-') {
        touched.add(line);
      } else if (c == ' ') {
        line++;
      }
    }
    return touched.isEmpty() ? null : touched;
  }

  // Drops findings entirely in unchanged code; files without a usable diff keep all their findings.
  public static Scoped scopeToChanges(List<Finding> findings, List<ChangedFile> files) {
    Map<String, Set<Integer>> touched = new HashMap<>();
    for (ChangedFile f : files) {
      Set<Integer> t = touchedLines(f.patch());
      if (t != null) {
        touched.put(f.path(), t);
      }
    }

    List<Finding> kept = new ArrayList<>();
    int dropped = 0;
    for (Finding f : findings) {
      Set<Integer> lines = touched.get(f.file);
      if (lines == null || overlaps(lines, f.line, f.endLine)) {
        kept.add(f);
      } else {
        dropped++;
      }
    }
    return new Scoped(kept, dropped);
  }

  private static boolean overlaps(Set<Integer> lines, int start, int end) {
    if (end < start) {
      end = start;
    }
    for (int l = start; l <= end; l++) {
      if (lines.contains(l)) {
        return true;
      }
    }
    return false;
  }
}
