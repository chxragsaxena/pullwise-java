package io.github.chxragsaxena.pullwise.backend.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import java.util.List;
import org.junit.jupiter.api.Test;

class GoAnalyzerTest {

  static List<Finding> analyze(int threshold, String content) {
    return new GoAnalyzer(threshold).analyze(List.of(new ChangedFile("main.go", "go", "", content)));
  }

  static List<Integer> linesOf(List<Finding> findings, String check) {
    return findings.stream().filter(f -> f.checkId.equals(check)).map(f -> f.line).toList();
  }

  static long count(List<Finding> findings, String check) {
    return findings.stream().filter(f -> f.checkId.equals(check)).count();
  }

  @Test
  void ignoredError() {
    String src = """
        package p

        import "os"

        func good1() {
        	_, err := os.ReadFile("a") // error kept: not flagged
        	_ = err
        }

        func good2(m map[string]int) {
        	_, ok := m["k"] // map index, not a call: not flagged
        	_ = ok
        }

        func good3(x any) {
        	_, ok := x.(int) // type assertion, not a call: not flagged
        	_ = ok
        }

        func good4() {
        	a, _ := 1, 2 // two RHS values, not one call's results: not flagged
        	_ = a
        }

        func bad1() {
        	data, _ := os.ReadFile("a")
        	_ = data
        }

        func bad2() {
        	var data []byte
        	data, _ = os.ReadFile("a") // plain assignment, not just :=
        	_ = data
        }
        """;
    List<Finding> findings = analyze(0, src);
    assertEquals(2, findings.size());
    assertEquals(List.of(26, 32), linesOf(findings, "ignored-error"));
    Finding f = findings.get(0);
    assertEquals("main.go", f.file);
    assertEquals("go", f.skillId);
    assertFalse(f.evidence.isEmpty() || f.found.isEmpty() || f.why.isEmpty() || f.improvement.isEmpty());
  }

  @Test
  void contextNotFirst() {
    String src = """
        package p

        import "context"

        func Fetch(id int, ctx context.Context) error { return nil }

        func Good(ctx context.Context, id int) error { return nil }

        func NoContext(id int) error { return nil }

        type T struct{}

        func (t *T) M(id int, ctx context.Context) error { return nil }

        func (t T) N(ctx context.Context) error { return nil }
        """;
    List<Finding> findings = analyze(0, src);
    assertEquals(2, findings.size());
    assertEquals("context-not-first", findings.get(0).checkId);
    assertEquals(5, findings.get(0).line);
    assertTrue(findings.get(0).found.contains("Fetch") && findings.get(0).found.contains("parameter 2"));
    assertTrue(findings.get(1).found.contains("(*T).M"));
  }

  @Test
  void contextFromAnotherPackageIsNotFlagged() {
    String src = """
        package p

        import ctx "example.com/context"

        func F(id int, c ctx.Context) error { return nil }
        """;
    assertTrue(analyze(0, src).isEmpty());
  }

  @Test
  void httpCallWithoutContext() {
    String src = """
        package p

        import "net/http"

        func f() {
        	http.Get("http://x")
        	http.Post("http://x", "text/plain", nil)
        	http.Head("http://x")
        	http.PostForm("http://x", nil)
        	req, _ := http.NewRequest("GET", "http://x", nil)
        	_ = req
        }
        """;
    List<Finding> findings = analyze(0, src);
    assertEquals(5, findings.size());
    assertEquals(4, count(findings, "http-call-without-context"));
    assertEquals(1, count(findings, "ignored-error"));
  }

  @Test
  void httpCallFollowsAnImportAlias() {
    String src = """
        package p

        import httpclient "net/http"

        func f() { httpclient.Get("http://x") }
        """;
    List<Finding> findings = analyze(0, src);
    assertEquals(1, findings.size());
    assertEquals("http-call-without-context", findings.get(0).checkId);
  }

  @Test
  void localGetIsNotHttpGet() {
    String src = """
        package p

        func Get(x string) string { return x }

        func f() { Get("x") }
        """;
    assertTrue(analyze(0, src).isEmpty());
  }

  @Test
  void highComplexity() {
    String src = """
        package p

        func simple(x int) int {
        	if x > 0 {
        		return 1
        	}
        	return 0
        }
        """;
    assertTrue(analyze(5, src).isEmpty());
    List<Finding> findings = analyze(1, src);
    assertEquals(1, findings.size());
    Finding f = findings.get(0);
    assertEquals("high-complexity", f.checkId);
    assertEquals(3, f.line);
    assertEquals(8, f.endLine);
    assertTrue(f.evidence.contains("is 2"));
  }

  @Test
  void complexityCountsBranchesAndLogicalOperators() {
    String src = """
        package p

        func f(a, b, c bool) int {
        	switch {
        	case a && b:
        		return 1
        	case b || c:
        		return 2
        	}
        	for i := 0; i < 10; i++ {
        		if i == 5 {
        			continue
        		}
        	}
        	return 0
        }
        """;
    // base 1 + 2 cases + && + || + for + if = 7
    List<Finding> findings = analyze(6, src);
    assertEquals(1, findings.size());
    assertTrue(findings.get(0).evidence.contains("is 7"), findings.get(0).evidence);
    assertTrue(analyze(7, src).isEmpty());
  }

  @Test
  void defaultThresholdIs15() {
    StringBuilder src = new StringBuilder("package p\n\nfunc f(n int) int {\n");
    for (int i = 0; i < 15; i++) {
      src.append("\tif n == ").append(i).append(" { return ").append(i).append(" }\n");
    }
    src.append("\treturn -1\n}\n");
    assertEquals(1, analyze(0, src.toString()).size());
    assertEquals(1, analyze(-1, src.toString()).size());
  }

  @Test
  void brokenFileIsSkipped() {
    List<Finding> findings = new GoAnalyzer(0).analyze(List.of(
        new ChangedFile("broken.go", "go", "", "package p\nfunc ( {"),
        new ChangedFile("fine.go", "go", "", "package p\nimport \"os\"\nfunc f() { data, _ := os.ReadFile(\"a\"); _ = data }\n")));
    assertEquals(1, findings.size());
    assertEquals("fine.go", findings.get(0).file);
  }

  @Test
  void otherLanguagesAndEmptyFilesAreSkipped() {
    List<Finding> findings = new GoAnalyzer(0).analyze(List.of(
        new ChangedFile("app.ts", "typescript", "", "const x: any = 1;"),
        new ChangedFile("empty.go", "go", "", ""),
        new ChangedFile("blank.go", "go", "", "   \n\t\n")));
    assertTrue(findings.isEmpty());
  }

  @Test
  void severityAndSourceAreLeftForTheService() {
    Finding f = analyze(0, "package p\nimport \"os\"\nfunc f() { data, _ := os.ReadFile(\"a\"); _ = data }\n").get(0);
    assertEquals("", f.severity);
    assertEquals("", f.source);
    assertEquals(0, f.confidence);
    assertEquals("", f.lesson);
  }
}
