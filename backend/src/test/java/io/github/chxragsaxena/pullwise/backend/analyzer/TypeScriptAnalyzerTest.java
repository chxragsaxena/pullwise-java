package io.github.chxragsaxena.pullwise.backend.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import java.util.List;
import org.junit.jupiter.api.Test;

class TypeScriptAnalyzerTest {

  static List<Finding> analyze(int threshold, String path, String content) {
    return new TypeScriptAnalyzer(threshold).analyze(List.of(new ChangedFile(path, "typescript", "", content)));
  }

  static List<Finding> analyze(String content) {
    return analyze(0, "main.ts", content);
  }

  static List<Integer> lines(List<Finding> findings) {
    return findings.stream().map(f -> f.line).toList();
  }

  @Test
  void looseEquality() {
    String src = """

        function good1(a: number, b: number) { return a === b; }
        function good2(a: number, b: number) { return a !== b; }
        function bad1(a: number, b: number) { return a == b; }
        function bad2(a: number, b: number) { return a != b; }
        """;
    List<Finding> findings = analyze(src);
    assertEquals(List.of(4, 5), lines(findings));
    assertTrue(findings.stream().allMatch(f -> f.checkId.equals("loose-equality")));
    assertTrue(findings.get(0).improvement.contains("==="));
    assertTrue(findings.get(1).improvement.contains("!=="));
  }

  @Test
  void anyType() {
    String src = """

        function good(x: number): string { return String(x); }
        function badParam(x: any): string { return String(x); }
        function badReturn(x: number): any { return x; }
        """;
    List<Finding> findings = analyze(src);
    assertEquals(2, findings.size());
    assertTrue(findings.stream().allMatch(f -> f.checkId.equals("any-type")));
    assertTrue(findings.get(0).found.contains("parameter"), findings.get(0).found);
    assertTrue(findings.get(1).found.contains("return type"), findings.get(1).found);
  }

  @Test
  void consoleLog() {
    String src = """

        function f() {
          console.error("kept: a real error");
          console.warn("kept: a real warning");
          console.log("flagged: looks like debug output");
        }
        """;
    List<Finding> findings = analyze(src);
    assertEquals(1, findings.size());
    assertEquals("console-log-left-in", findings.get(0).checkId);
    assertEquals(5, findings.get(0).line);
  }

  @Test
  void otherLogMethodsAreNotFlagged() {
    String src = """

        const logger = { log: (s: string) => {} };
        logger.log("not console, must not be flagged");
        """;
    assertTrue(analyze(src).isEmpty());
  }

  @Test
  void unhandledPromise() {
    String src = """

        loadData().then(r => use(r));
        loadData().then(r => use(r)).catch(e => {});
        const p = loadData().then(r => use(r));
        f();
        """;
    List<Finding> findings = analyze(src);
    assertEquals(1, findings.size());
    assertEquals("unhandled-promise", findings.get(0).checkId);
    assertEquals(2, findings.get(0).line);
  }

  @Test
  void fetchWithoutAbortSignal() {
    String src = """

        fetch(url);
        fetch(url, { signal: ctrl.signal });
        fetch(url, { headers: { "X-Test": "1" } });
        fetch(url, opts);
        """;
    List<Finding> findings = analyze(src);
    assertEquals(List.of(2, 4), lines(findings));
    assertTrue(findings.stream().allMatch(f -> f.checkId.equals("fetch-without-abort-signal")));
  }

  @Test
  void highComplexity() {
    String src = """

        function simple(x: number): number {
          if (x > 0) { return 1; }
          return 0;
        }
        """;
    assertTrue(analyze(5, "main.ts", src).isEmpty());
    List<Finding> findings = analyze(1, "main.ts", src);
    assertEquals(1, findings.size());
    assertEquals("high-complexity", findings.get(0).checkId);
    assertTrue(findings.get(0).found.contains("simple"));
  }

  @Test
  void complexityCountsBranchesAndLogicalOperators() {
    String src = """

        function f(a: boolean, b: boolean, c: boolean): number {
          switch (true) {
            case a && b:
              return 1;
            case b || c:
              return 2;
          }
          for (let i = 0; i < 10; i++) {
            if (i === 5) { continue; }
          }
          return 0;
        }
        """;
    // base 1 + 2 cases + && + || + for + if = 7
    List<Finding> findings = analyze(6, "main.ts", src);
    assertEquals(1, findings.size());
    assertTrue(findings.get(0).evidence.contains("is 7"), findings.get(0).evidence);
    assertTrue(analyze(7, "main.ts", src).isEmpty());
  }

  @Test
  void tsxFilesParseJsx() {
    String src = """

        function Greeting(name: any) {
          return <div>Hello, {name}</div>;
        }
        """;
    List<Finding> findings = analyze(0, "main.tsx", src);
    assertEquals(1, findings.size());
    assertEquals("any-type", findings.get(0).checkId);
  }

  @Test
  void otherLanguagesAndEmptyFilesAreSkipped() {
    List<Finding> findings = new TypeScriptAnalyzer(0).analyze(List.of(
        new ChangedFile("app.go", "go", "", "package main"),
        new ChangedFile("empty.ts", "typescript", "", ""),
        new ChangedFile("blank.ts", "typescript", "", "   \n\t\n")));
    assertTrue(findings.isEmpty());
  }

  @Test
  void severityAndSourceAreLeftForTheService() {
    List<Finding> findings = analyze("const x: any = 1;\n");
    assertEquals(1, findings.size());
    Finding f = findings.get(0);
    assertEquals("", f.severity);
    assertEquals("", f.source);
    assertEquals("typescript", f.skillId);
  }
}
