package io.github.chxragsaxena.pullwise.backend.analyzer;

import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.treesitter.TSNode;
import org.treesitter.TreeSitterGo;

// Deterministic checks for Go source, the checks of the go skill.
public class GoAnalyzer implements StaticAnalyzer {

  private static final Logger log = LoggerFactory.getLogger(GoAnalyzer.class);
  static final int DEFAULT_COMPLEXITY_THRESHOLD = 15;
  static final Set<String> HTTP_FUNCS_WITHOUT_CONTEXT = Set.of("Get", "Post", "Head", "PostForm");

  private final int complexityThreshold;

  public GoAnalyzer(int complexityThreshold) {
    this.complexityThreshold = complexityThreshold > 0 ? complexityThreshold : DEFAULT_COMPLEXITY_THRESHOLD;
  }

  @Override
  public List<Finding> analyze(List<ChangedFile> files) {
    List<Finding> findings = new ArrayList<>();
    for (ChangedFile file : files) {
      if (!file.language().equals(Languages.GO) || file.content() == null || file.content().isBlank()) {
        continue;
      }
      try (SyntaxTree src = new SyntaxTree(new TreeSitterGo(), file.content(), file.path(), "go")) {
        // Like the Go compiler, skip a file that does not parse.
        if (src.root().hasError()) {
          log.warn("goast: skipping a file that failed to parse: {}", file.path());
          continue;
        }
        findings.addAll(analyzeFile(src));
      }
    }
    return findings;
  }

  private List<Finding> analyzeFile(SyntaxTree src) {
    String ctxPkg = importedName(src, "context");
    String httpPkg = importedName(src, "net/http");
    List<Finding> findings = new ArrayList<>();

    SyntaxTree.walk(src.root(), n -> {
      switch (n.getType()) {
        case "assignment_statement", "short_var_declaration" -> add(findings, checkIgnoredError(src, n));
        case "call_expression" -> {
          if (httpPkg != null) {
            add(findings, checkHttpWithoutContext(src, n, httpPkg));
          }
        }
        case "function_declaration", "method_declaration" -> {
          if (ctxPkg != null) {
            add(findings, checkContextNotFirst(src, n, ctxPkg));
          }
          add(findings, checkHighComplexity(src, n, complexityThreshold));
        }
        default -> { }
      }
    });
    return findings;
  }

  private static void add(List<Finding> findings, Finding f) {
    if (f != null) {
      findings.add(f);
    }
  }

  // The name a package is imported under, or null if it is not imported (or imported as _ or .).
  static String importedName(SyntaxTree src, String path) {
    String[] result = {null};
    SyntaxTree.walk(src.root(), n -> {
      if (!n.getType().equals("import_spec") || result[0] != null) {
        return;
      }
      TSNode pathNode = SyntaxTree.field(n, "path");
      if (pathNode == null) {
        return;
      }
      String quoted = src.text(pathNode);
      if (quoted.length() < 2 || !quoted.substring(1, quoted.length() - 1).equals(path)) {
        return;
      }
      TSNode name = SyntaxTree.field(n, "name");
      if (name == null) {
        result[0] = path.substring(path.lastIndexOf('/') + 1);
      } else if (!src.text(name).equals("_") && !src.text(name).equals(".")) {
        result[0] = src.text(name);
      } else {
        result[0] = "";
      }
    });
    return result[0] == null || result[0].isEmpty() ? null : result[0];
  }

  // The trimmed source between two byte offsets, cut at 200 characters.
  static String snippet(SyntaxTree src, int startByte, int endByte) {
    String text = src.text(startByte, endByte).strip();
    return text.length() > 200 ? text.substring(0, 200) + " ..." : text;
  }

  static String snippet(SyntaxTree src, TSNode n) {
    return snippet(src, n.getStartByte(), n.getEndByte());
  }

  // "name", or "(*T).name" / "(T).name" for a method.
  static String funcLabel(SyntaxTree src, TSNode fd) {
    String name = src.text(SyntaxTree.field(fd, "name"));
    TSNode receiver = SyntaxTree.field(fd, "receiver");
    if (receiver == null || receiver.getNamedChildCount() == 0) {
      return name;
    }
    TSNode type = SyntaxTree.field(receiver.getNamedChild(0), "type");
    if (type == null) {
      return name;
    }
    if (type.getType().equals("pointer_type") && type.getNamedChildCount() == 1
        && type.getNamedChild(0).getType().equals("type_identifier")) {
      return "(*" + src.text(type.getNamedChild(0)) + ")." + name;
    }
    if (type.getType().equals("type_identifier")) {
      return "(" + src.text(type) + ")." + name;
    }
    return name;
  }

  // ignored-error: "x, _ := f()" throws away what Go convention reserves for an error.
  static Finding checkIgnoredError(SyntaxTree src, TSNode stmt) {
    TSNode left = SyntaxTree.field(stmt, "left");
    TSNode right = SyntaxTree.field(stmt, "right");
    if (left == null || right == null || left.getNamedChildCount() < 2 || right.getNamedChildCount() != 1) {
      return null;
    }
    TSNode last = left.getNamedChild(left.getNamedChildCount() - 1);
    if (!last.getType().equals("identifier") || !src.text(last).equals("_")) {
      return null;
    }
    TSNode call = right.getNamedChild(0);
    if (!call.getType().equals("call_expression")) {
      return null;
    }

    String found = "The result of `" + snippet(src, call)
        + "` is discarded with `_`, in the position Go convention reserves for an error.";
    String why = "If that value is an error, the failure becomes silent: execution continues as if nothing went wrong, "
        + "and the real cause is much harder to trace later. (This check is syntactic: a call whose last result "
        + "genuinely is not an error, such as a `(value, ok)` lookup, can also trigger it — check the callee's signature.)";
    String improvement = "Capture it as `err`, check `if err != nil`, and return or wrap it: `fmt.Errorf(\"...: %w\", err)`.";
    return src.finding("ignored-error", stmt, snippet(src, stmt), found, why, improvement);
  }

  // context-not-first: a function that takes context.Context anywhere but first.
  static Finding checkContextNotFirst(SyntaxTree src, TSNode fd, String ctxPkg) {
    TSNode params = SyntaxTree.field(fd, "parameters");
    if (SyntaxTree.field(fd, "body") == null || params == null) {
      return null;
    }

    int position = 0;
    int index = -1;
    for (int i = 0; i < params.getNamedChildCount() && index < 0; i++) {
      TSNode p = params.getNamedChild(i);
      if (!p.getType().equals("parameter_declaration") && !p.getType().equals("variadic_parameter_declaration")) {
        continue;
      }
      // "a, b int" declares two parameters; "int" alone declares one.
      int names = 0;
      for (int c = 0; c < p.getChildCount(); c++) {
        if ("name".equals(p.getFieldNameForChild(c))) {
          names++;
        }
      }
      TSNode type = SyntaxTree.field(p, "type");
      if (isContext(src, type, ctxPkg) && p.getType().equals("parameter_declaration")) {
        index = position;
      }
      position += Math.max(names, 1);
    }
    if (index <= 0) {
      return null;
    }

    TSNode signatureEnd = SyntaxTree.field(fd, "result") != null ? SyntaxTree.field(fd, "result") : params;
    String name = funcLabel(src, fd);
    String found = "`" + name + "` accepts context.Context as parameter " + (index + 1) + ", not the first.";
    String why = "Go code conventionally puts ctx first, so callers, tools and readers can rely on it without checking each signature.";
    String improvement = "Move context.Context to be the first parameter of " + name + ".";
    return src.finding("context-not-first", fd, signatureEnd, snippet(src, fd.getStartByte(), signatureEnd.getEndByte()),
        found, why, improvement);
  }

  private static boolean isContext(SyntaxTree src, TSNode type, String ctxPkg) {
    if (type == null || !type.getType().equals("qualified_type")) {
      return false;
    }
    TSNode pkg = SyntaxTree.field(type, "package");
    TSNode name = SyntaxTree.field(type, "name");
    return pkg != null && name != null && src.text(pkg).equals(ctxPkg) && src.text(name).equals("Context");
  }

  // http-call-without-context: http.Get and friends cannot be cancelled.
  static Finding checkHttpWithoutContext(SyntaxTree src, TSNode call, String httpPkg) {
    TSNode fn = SyntaxTree.field(call, "function");
    if (fn == null || !fn.getType().equals("selector_expression")) {
      return null;
    }
    TSNode operand = SyntaxTree.field(fn, "operand");
    TSNode field = SyntaxTree.field(fn, "field");
    if (operand == null || field == null || !operand.getType().equals("identifier")
        || !src.text(operand).equals(httpPkg) || !HTTP_FUNCS_WITHOUT_CONTEXT.contains(src.text(field))) {
      return null;
    }

    String text = snippet(src, call);
    String found = "`" + text + "` has no way to accept a context, so the request cannot be cancelled or given a deadline.";
    String why = "If the caller gives up or the server stalls, this call keeps running and holds a connection open for as long as it takes to fail or succeed.";
    String improvement = "Build the request with http.NewRequestWithContext(ctx, ...) and send it with an *http.Client.";
    return src.finding("http-call-without-context", call, text, found, why, improvement);
  }

  // high-complexity: too many independent paths through one function.
  static Finding checkHighComplexity(SyntaxTree src, TSNode fd, int threshold) {
    TSNode body = SyntaxTree.field(fd, "body");
    if (body == null) {
      return null;
    }

    int[] complexity = {1};
    SyntaxTree.walk(body, n -> {
      switch (n.getType()) {
        case "if_statement", "for_statement", "expression_case", "type_case", "communication_case", "default_case" ->
            complexity[0]++;
        case "binary_expression" -> {
          TSNode op = SyntaxTree.field(n, "operator");
          if (op != null && (op.getType().equals("&&") || op.getType().equals("||"))) {
            complexity[0]++;
          }
        }
        default -> { }
      }
    });
    if (complexity[0] <= threshold) {
      return null;
    }

    String name = funcLabel(src, fd);
    String evidence = "Cyclomatic complexity of " + name + " is " + complexity[0] + " (threshold " + threshold + ").";
    String found = name + " has " + complexity[0] + " independent paths through it.";
    String why = "Each extra branch is another case to test and hold in your head. Functions this size tend to hide bugs in their rarely exercised paths.";
    String improvement = "Extract validation, branching or response handling into smaller, named functions.";
    return src.finding("high-complexity", fd, evidence, found, why, improvement);
  }
}
