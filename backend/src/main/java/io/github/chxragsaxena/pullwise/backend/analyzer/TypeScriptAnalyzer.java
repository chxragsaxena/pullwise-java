package io.github.chxragsaxena.pullwise.backend.analyzer;

import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import java.util.ArrayList;
import java.util.List;
import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TreeSitterTsx;
import org.treesitter.TreeSitterTypescript;

// Deterministic checks for TypeScript source, the checks of the typescript skill.
public class TypeScriptAnalyzer implements StaticAnalyzer {

  static final int DEFAULT_COMPLEXITY_THRESHOLD = 15;

  private final int complexityThreshold;

  public TypeScriptAnalyzer(int complexityThreshold) {
    this.complexityThreshold = complexityThreshold > 0 ? complexityThreshold : DEFAULT_COMPLEXITY_THRESHOLD;
  }

  @Override
  public List<Finding> analyze(List<ChangedFile> files) {
    List<Finding> findings = new ArrayList<>();
    for (ChangedFile file : files) {
      if (!file.language().equals(Languages.TYPESCRIPT) || file.content() == null || file.content().isBlank()) {
        continue;
      }
      try (SyntaxTree src = new SyntaxTree(grammarFor(file.path()), file.content(), file.path(), "typescript")) {
        findings.addAll(analyzeFile(src));
      }
    }
    return findings;
  }

  static TSLanguage grammarFor(String path) {
    return path.endsWith(".tsx") ? new TreeSitterTsx() : new TreeSitterTypescript();
  }

  private List<Finding> analyzeFile(SyntaxTree src) {
    List<Finding> findings = new ArrayList<>();
    SyntaxTree.walk(src.root(), n -> {
      switch (n.getType()) {
        case "binary_expression" -> add(findings, checkLooseEquality(src, n));
        case "predefined_type" -> add(findings, checkAnyType(src, n));
        case "expression_statement" -> add(findings, checkUnhandledPromise(src, n));
        case "call_expression" -> {
          add(findings, checkConsoleLog(src, n));
          add(findings, checkFetchWithoutSignal(src, n));
        }
        case "function_declaration" -> add(findings, checkHighComplexity(src, n, complexityThreshold));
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

  // loose-equality: == and != convert types before comparing.
  static Finding checkLooseEquality(SyntaxTree src, TSNode node) {
    TSNode op = SyntaxTree.field(node, "operator");
    if (op == null || (!op.getType().equals("==") && !op.getType().equals("!="))) {
      return null;
    }
    String strict = op.getType().equals("==") ? "===" : "!==";
    String text = src.text(node);
    String found = "`" + text + "` uses loose equality (`" + op.getType() + "`), which converts the operands' types before comparing.";
    String why = "Loose equality has surprising coercion rules (`0 == false`, `\"\" == 0`, `null == undefined`), so it can match or fail to match in ways that don't reflect the actual values.";
    String improvement = "Use strict equality instead: replace `" + op.getType() + "` with `" + strict + "`.";
    return src.finding("loose-equality", node, text, found, why, improvement);
  }

  // any-type: `any` turns type checking off.
  static Finding checkAnyType(SyntaxTree src, TSNode node) {
    if (!src.text(node).equals("any")) {
      return null;
    }
    // type_annotation -> predefined_type; its parent names what this types.
    String what = "This";
    TSNode annotation = SyntaxTree.parent(node);
    TSNode owner = annotation == null ? null : SyntaxTree.parent(annotation);
    if (owner != null) {
      switch (owner.getType()) {
        case "required_parameter", "optional_parameter" -> what = "This parameter";
        case "function_declaration", "method_definition", "arrow_function" -> what = "This function's return type";
        case "variable_declarator", "public_field_definition" -> what = "This value";
        default -> { }
      }
    }
    String found = what + " is typed `any`, which disables type checking for it.";
    String why = "Anything assigned to or read from an `any` value skips type checking entirely, so mistakes that TypeScript would normally catch at compile time (wrong property name, wrong argument type) surface at runtime instead, if at all.";
    String improvement = "Give it the real type, or `unknown` if the type genuinely isn't known yet — `unknown` still forces a check before use.";
    return src.finding("any-type", node, src.text(node), found, why, improvement);
  }

  // console-log-left-in: debug output left in the change.
  static Finding checkConsoleLog(SyntaxTree src, TSNode call) {
    TSNode fn = SyntaxTree.field(call, "function");
    if (fn == null || !fn.getType().equals("member_expression")) {
      return null;
    }
    TSNode obj = SyntaxTree.field(fn, "object");
    TSNode prop = SyntaxTree.field(fn, "property");
    if (obj == null || prop == null || !src.text(obj).equals("console") || !src.text(prop).equals("log")) {
      return null;
    }
    String text = src.text(call);
    String found = "`" + text + "` looks like debug output left in the code.";
    String why = "Console output left behind clutters production logs (or a browser's console) with information that was only useful while writing this change.";
    String improvement = "Remove it, or replace it with a real logger call if the output needs to stay.";
    return src.finding("console-log-left-in", call, text, found, why, improvement);
  }

  // unhandled-promise: a bare `.then()` statement with nothing catching a rejection.
  static Finding checkUnhandledPromise(SyntaxTree src, TSNode stmt) {
    if (stmt.getNamedChildCount() != 1) {
      return null;
    }
    TSNode call = stmt.getNamedChild(0);
    if (!call.getType().equals("call_expression")) {
      return null;
    }
    TSNode fn = SyntaxTree.field(call, "function");
    if (fn == null || !fn.getType().equals("member_expression")) {
      return null;
    }
    TSNode prop = SyntaxTree.field(fn, "property");
    if (prop == null || !src.text(prop).equals("then")) {
      return null;
    }
    String text = src.text(stmt);
    String found = "`" + text + "` ends in `.then()` with no `.catch()`, and its result is not awaited, returned or assigned.";
    String why = "If the promise rejects, nothing handles it: in Node this can crash the process, and in a browser it's a silent unhandled rejection.";
    String improvement = "Add a `.catch(...)` to the chain, or `await` it inside a `try`/`catch`.";
    return src.finding("unhandled-promise", stmt, text, found, why, improvement);
  }

  // fetch-without-abort-signal: a fetch that can never be cancelled.
  static Finding checkFetchWithoutSignal(SyntaxTree src, TSNode call) {
    TSNode fn = SyntaxTree.field(call, "function");
    if (fn == null || !fn.getType().equals("identifier") || !src.text(fn).equals("fetch")) {
      return null;
    }
    TSNode args = SyntaxTree.field(call, "arguments");
    if (args == null) {
      return null;
    }
    if (args.getNamedChildCount() >= 2) {
      TSNode opts = args.getNamedChild(1);
      if (!opts.getType().equals("object")) {
        return null; // not a literal we can inspect; don't guess
      }
      for (int i = 0; i < opts.getNamedChildCount(); i++) {
        TSNode pair = opts.getNamedChild(i);
        TSNode key = pair.getType().equals("pair") ? SyntaxTree.field(pair, "key") : null;
        if (key != null && src.text(key).equals("signal")) {
          return null;
        }
      }
    }
    String text = src.text(call);
    String found = "`" + text + "` has no AbortSignal, so the request cannot be cancelled.";
    String why = "If the caller gives up (navigates away, times out, retries), this request keeps running on the network and its eventual response is wasted work.";
    String improvement = "Pass an AbortController's signal: `fetch(url, { signal: controller.signal })`, and call `controller.abort()` when the request should stop.";
    return src.finding("fetch-without-abort-signal", call, text, found, why, improvement);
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
        case "if_statement", "for_statement", "for_in_statement", "while_statement", "do_statement", "switch_case",
            "ternary_expression" -> complexity[0]++;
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
    TSNode id = SyntaxTree.field(fn, "name");
    String name = id == null ? "This function" : "`" + src.text(id) + "`";
    String evidence = "Cyclomatic complexity of " + name + " is " + complexity[0] + " (threshold " + threshold + ").";
    String found = name + " has " + complexity[0] + " independent paths through it.";
    String why = "Each extra branch is another case to test and hold in your head. Functions this size tend to hide bugs in their rarely exercised paths.";
    String improvement = "Extract validation, branching or response handling into smaller, named functions.";
    return src.finding("high-complexity", fn, evidence, found, why, improvement);
  }
}
