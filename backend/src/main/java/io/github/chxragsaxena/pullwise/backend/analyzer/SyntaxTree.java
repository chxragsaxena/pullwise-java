package io.github.chxragsaxena.pullwise.backend.analyzer;

import io.github.chxragsaxena.pullwise.backend.review.Finding;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TSParser;
import org.treesitter.TSTree;
import org.treesitter.TSTreeCursor;

// One parsed source file, with helpers that turn tree-sitter nodes into the fields a Finding needs.
public class SyntaxTree implements AutoCloseable {

  private final TSParser parser = new TSParser();
  private final TSTree tree;
  private final byte[] bytes;
  private final String path;
  private final String skillId;

  public SyntaxTree(TSLanguage language, String content, String path, String skillId) {
    parser.setLanguage(language);
    this.tree = parser.parseString(null, content);
    this.bytes = content.getBytes(StandardCharsets.UTF_8);
    this.path = path;
    this.skillId = skillId;
  }

  public TSNode root() {
    return tree.getRootNode();
  }

  @Override
  public void close() {
    tree.close();
    parser.close();
  }

  // Visits n and every named node below it, parents first, stepping with a cursor (child-by-index is slow).
  public static void walk(TSNode n, Consumer<TSNode> visit) {
    visit.accept(n);
    try (TSTreeCursor cursor = new TSTreeCursor(n)) {
      if (!cursor.gotoFirstChild()) {
        return;
      }
      while (true) {
        TSNode current = cursor.currentNode();
        if (current.isNamed()) {
          visit.accept(current);
        }
        if (cursor.gotoFirstChild()) {
          continue;
        }
        // No children: move to the next sibling, climbing up until there is one.
        while (!cursor.gotoNextSibling()) {
          if (!cursor.gotoParent()) {
            return;
          }
        }
      }
    }
  }

  // The child in this field, or null if there is none.
  public static TSNode field(TSNode n, String name) {
    TSNode child = n.getChildByFieldName(name);
    return child == null || child.isNull() ? null : child;
  }

  // The parent node, or null at the root.
  public static TSNode parent(TSNode n) {
    TSNode p = n.getParent();
    return p == null || p.isNull() ? null : p;
  }

  public String text(TSNode n) {
    return text(n.getStartByte(), n.getEndByte());
  }

  public String text(int startByte, int endByte) {
    return new String(bytes, startByte, endByte - startByte, StandardCharsets.UTF_8);
  }

  // 1-based line where the node starts.
  public static int line(TSNode n) {
    return n.getStartPoint().getRow() + 1;
  }

  // 1-based last line, or 0 when the node fits on one line.
  public static int endLine(TSNode start, TSNode end) {
    int a = start.getStartPoint().getRow();
    int b = end.getEndPoint().getRow();
    return a == b ? 0 : b + 1;
  }

  public Finding finding(String checkId, TSNode n, String evidence, String found, String why, String improvement) {
    return finding(checkId, n, n, evidence, found, why, improvement);
  }

  // A finding that spans from the start of one node to the end of another.
  public Finding finding(String checkId, TSNode start, TSNode end, String evidence, String found, String why,
      String improvement) {
    Finding f = new Finding();
    f.skillId = skillId;
    f.checkId = checkId;
    f.file = path;
    f.line = line(start);
    f.endLine = endLine(start, end);
    f.evidence = evidence;
    f.found = found;
    f.why = why;
    f.improvement = improvement;
    return f;
  }
}
