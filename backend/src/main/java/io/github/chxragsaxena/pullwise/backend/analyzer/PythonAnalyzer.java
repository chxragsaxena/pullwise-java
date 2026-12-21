package io.github.chxragsaxena.pullwise.backend.analyzer;

import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.treesitter.TSNode;
import org.treesitter.TreeSitterPython;

// Deterministic checks for Python source, the checks of the python skill.
public class PythonAnalyzer implements StaticAnalyzer {

  static final int DEFAULT_COMPLEXITY_THRESHOLD = 15;
  static final Set<String> MUTABLE_CONSTRUCTORS = Set.of("list", "dict", "set");
  static final Set<String> REQUEST_METHODS = Set.of("get", "post", "put", "patch", "delete", "head", "options", "request");

  private final int complexityThreshold;

  public PythonAnalyzer(int complexityThreshold) {
    this.complexityThreshold = complexityThreshold > 0 ? complexityThreshold : DEFAULT_COMPLEXITY_THRESHOLD;
  }

  @Override
  public List<Finding> analyze(List<ChangedFile> files) {
    List<Finding> findings = new ArrayList<>();
    for (ChangedFile file : files) {
      if (!file.language().equals(Languages.PYTHON) || file.content() == null || file.content().isBlank()) {
        continue;
      }
      try (SyntaxTree src = new SyntaxTree(new TreeSitterPython(), file.content(), file.path(), "python")) {
        findings.addAll(analyzeFile(src));
      }
    }
    return findings;
  }

  private List<Finding> analyzeFile(SyntaxTree src) {
    List<Finding> findings = new ArrayList<>();
    SyntaxTree.walk(src.root(), n -> {
      switch (n.getType()) {
        case "except_clause" -> {
          add(findings, checkBareExcept(src, n));
          add(findings, checkSwallowedException(src, n));
        }
        case "default_parameter", "typed_default_parameter" -> add(findings, checkMutableDefault(src, n));
        case "call" -> add(findings, checkRequestWithoutTimeout(src, n));
        case "function_definition" -> add(findings, checkHighComplexity(src, n, complexityThreshold));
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

  // The first line of a node's text, so a long block does not fill the finding.
  static String excerpt(SyntaxTree src, TSNode n) {
    String text = src.text(n);
    int newline = text.indexOf('\n');
    return newline < 0 ? text : text.substring(0, newline) + " ...";
  }

  // The block of an except clause: always its last named child.
  static TSNode exceptBody(TSNode clause) {
    if (clause.getNamedChildCount() == 0) {
      return null;
    }
    TSNode last = clause.getNamedChild(clause.getNamedChildCount() - 1);
    return last.getType().equals("block") ? last : null;
  }

  // bare-except: `except:` catches everything, even Ctrl-C.
  static Finding checkBareExcept(SyntaxTree src, TSNode clause) {
    // A bare clause holds only its block; a typed one also holds the exception expression.
    if (clause.getNamedChildCount() != 1 || exceptBody(clause) == null) {
      return null;
    }
    String found = "`except:` with no exception type catches everything, including KeyboardInterrupt and SystemExit.";
    String why = "Catching every exception hides real bugs and makes the program impossible to interrupt with Ctrl-C or to shut down cleanly; the failure surfaces somewhere else, much later.";
    String improvement = "Catch the specific exceptions you can handle, for example `except ValueError:`. If you truly need a catch-all, use `except Exception:` and log it.";
    return src.finding("bare-except", clause, excerpt(src, clause), found, why, improvement);
  }

  // swallowed-exception: an except block that only says `pass` or `...`.
  static Finding checkSwallowedException(SyntaxTree src, TSNode clause) {
    TSNode body = exceptBody(clause);
    if (body == null || body.getNamedChildCount() != 1) {
      return null;
    }
    TSNode only = body.getNamedChild(0);
    boolean isPass = only.getType().equals("pass_statement");
    boolean isEllipsis = only.getType().equals("expression_statement") && only.getNamedChildCount() == 1
        && only.getNamedChild(0).getType().equals("ellipsis");
    if (!isPass && !isEllipsis) {
      return null;
    }
    String found = "This `except` block does nothing, so the error is silently ignored.";
    String why = "When the operation fails, nothing records it and the code carries on as if it had worked, which turns a clear error into confusing wrong behaviour later.";
    String improvement = "Handle the error, or at least log it with `logging.exception(...)`. If ignoring it is intended, say why in a comment and catch only the specific exception.";
    return src.finding("swallowed-exception", clause, excerpt(src, clause), found, why, improvement);
  }

  // mutable-default-argument: `def f(items=[])` shares one list between calls.
  static Finding checkMutableDefault(SyntaxTree src, TSNode param) {
    TSNode value = SyntaxTree.field(param, "value");
    if (value == null) {
      return null;
    }
    switch (value.getType()) {
      case "list", "dictionary", "set", "list_comprehension", "dictionary_comprehension", "set_comprehension" -> { }
      case "call" -> {
        TSNode fn = SyntaxTree.field(value, "function");
        if (fn == null || !fn.getType().equals("identifier") || !MUTABLE_CONSTRUCTORS.contains(src.text(fn))) {
          return null;
        }
      }
      default -> {
        return null;
      }
    }
    TSNode id = SyntaxTree.field(param, "name");
    String name = id == null ? "This parameter" : "Parameter `" + src.text(id) + "`";
    String found = name + " defaults to a mutable value (`" + src.text(value) + "`).";
    String why = "Python builds a default value once, when the function is defined, so every call that relies on it shares the same object. Changes made in one call show up in the next.";
    String improvement = "Default to `None` and create the value inside the function: `def f(items=None): items = [] if items is None else items`.";
    return src.finding("mutable-default-argument", param, src.text(param), found, why, improvement);
  }

  // request-without-timeout: requests.get(...) with no timeout can hang forever.
  static Finding checkRequestWithoutTimeout(SyntaxTree src, TSNode call) {
    TSNode fn = SyntaxTree.field(call, "function");
    if (fn == null || !fn.getType().equals("attribute")) {
      return null;
    }
    TSNode obj = SyntaxTree.field(fn, "object");
    TSNode attr = SyntaxTree.field(fn, "attribute");
    if (obj == null || attr == null || !src.text(obj).equals("requests") || !REQUEST_METHODS.contains(src.text(attr))) {
      return null;
    }
    TSNode args = SyntaxTree.field(call, "arguments");
    if (args == null) {
      return null;
    }
    for (int i = 0; i < args.getNamedChildCount(); i++) {
      TSNode arg = args.getNamedChild(i);
      if (arg.getType().equals("dictionary_splat")) {
        return null; // **options might hold the timeout; don't guess
      }
      TSNode name = arg.getType().equals("keyword_argument") ? SyntaxTree.field(arg, "name") : null;
      if (name != null && src.text(name).equals("timeout")) {
        return null;
      }
    }
    String text = src.text(call);
    String found = "`" + text + "` has no `timeout`, so it can wait forever.";
    String why = "The requests library never times out by default. If the server stops answering, this call hangs, and with it the worker, request or script that made it.";
    String improvement = "Pass a timeout in seconds, for example `requests.get(url, timeout=10)`, or a `(connect, read)` pair.";
    return src.finding("request-without-timeout", call, text, found, why, improvement);
  }

  // high-complexity: too many independent paths through one function.
  static Finding checkHighComplexity(SyntaxTree src, TSNode fn, int threshold) {
    TSNode body = SyntaxTree.field(fn, "body");
    if (body == null) {
      return null;
    }
    int[] complexity = {1};
    SyntaxTree.walk(body, n -> {
      switch (n.getType()) {
        case "if_statement", "elif_clause", "for_statement", "while_statement", "except_clause",
            "conditional_expression", "case_clause", "boolean_operator" -> complexity[0]++;
        default -> { }
      }
    });
    if (complexity[0] <= threshold) {
      return null;
    }
    TSNode id = SyntaxTree.field(fn, "name");
    String name = id == null ? "This function" : "`" + src.text(id) + "`";
    String evidence = "Cyclomatic complexity of " + name + " is " + complexity[0] + " (threshold " + threshold + ").";
    String found = name + " has " + complexity[0] + " independent paths through it.";
    String why = "Each extra branch is another case to test and hold in your head. Functions this size tend to hide bugs in their rarely exercised paths.";
    String improvement = "Extract validation, branching or result handling into smaller, named functions.";
    return src.finding("high-complexity", fn, evidence, found, why, improvement);
  }
}
