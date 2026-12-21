package io.github.chxragsaxena.pullwise.backend.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import io.github.chxragsaxena.pullwise.backend.skills.SkillLoader;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PythonAnalyzerTest {

  static List<Finding> analyze(int threshold, String content) {
    return new PythonAnalyzer(threshold).analyze(List.of(new ChangedFile("app.py", "python", "", content)));
  }

  static List<Integer> linesOf(List<Finding> findings, String check) {
    return findings.stream().filter(f -> f.checkId.equals(check)).map(f -> f.line).toList();
  }

  @Test
  void bareExceptFlagsOnlyClausesWithNoType() {
    String src = """

        try:
            work()
        except:
            log()
        try:
            work()
        except ValueError:
            log()
        except (KeyError, TypeError) as e:
            log(e)
        except Exception:
            log()
        """;
    assertEquals(List.of(4), linesOf(analyze(0, src), "bare-except"));
  }

  @Test
  void swallowedExceptionFlagsPassAndEllipsisOnly() {
    String src = """

        try:
            work()
        except ValueError:
            pass
        try:
            work()
        except KeyError:
            ...
        try:
            work()
        except TypeError:
            log("x")
        try:
            work()
        except OSError:
            pass
            log("later")
        """;
    assertEquals(List.of(4, 8), linesOf(analyze(0, src), "swallowed-exception"));
  }

  @Test
  void bareExceptWithPassIsBothProblems() {
    List<Finding> findings = analyze(0, "try:\n    work()\nexcept:\n    pass\n");
    assertEquals(1, linesOf(findings, "bare-except").size());
    assertEquals(1, linesOf(findings, "swallowed-exception").size());
  }

  @Test
  void mutableDefaultArgument() {
    String src = """

        def good(a, b=None, c=0, d="x", e=(), f=frozenset(), g=len):
            pass
        def bad(a, b=[], c={}, d=set(), e: list = list(), f=dict(), g={1, 2}, h=[x for x in y]):
            pass
        """;
    List<Finding> findings = analyze(0, src);
    String flagged = findings.stream().filter(f -> f.checkId.equals("mutable-default-argument"))
        .map(f -> f.evidence).collect(Collectors.joining(" "));
    assertEquals("b=[] c={} d=set() e: list = list() f=dict() g={1, 2} h=[x for x in y]", flagged);
    assertTrue(findings.get(0).improvement.contains("None"));
  }

  @Test
  void requestWithoutTimeout() {
    String src = """

        import requests
        requests.get(url)
        requests.post(url, json=data)
        requests.get(url, timeout=5)
        requests.put(url, data, timeout=(3, 10))
        requests.get(url, **options)
        session.get(url)
        client.get(url)
        requests.Session()
        """;
    assertEquals(List.of(3, 4), linesOf(analyze(0, src), "request-without-timeout"));
  }

  @Test
  void complexityCountsBranchesAndBooleans() {
    String src = """

        def simple(a):
            return a

        def busy(a, b, c):
            if a and b or c:
                pass
            elif b:
                pass
            for i in a:
                while b:
                    pass
            try:
                pass
            except ValueError:
                pass
            x = 1 if a else 2
            match c:
                case 1:
                    pass
        """;
    // 1 + if + and + or + elif + for + while + except + conditional + case = 10
    assertTrue(linesOf(analyze(10, src), "high-complexity").isEmpty());
    List<Finding> findings = analyze(9, src);
    assertEquals(List.of(5), linesOf(findings, "high-complexity"));
    assertTrue(findings.get(0).evidence.contains("is 10"), findings.get(0).evidence);
    assertTrue(findings.get(0).evidence.contains("`busy`"), findings.get(0).evidence);
  }

  @Test
  void defaultThresholdIs15() {
    StringBuilder src = new StringBuilder("def f(a):\n");
    for (int i = 0; i < 15; i++) {
      src.append("    if a == ").append(i).append(":\n        pass\n");
    }
    assertEquals(1, linesOf(analyze(0, src.toString()), "high-complexity").size());
  }

  @Test
  void findingFieldsAreFilledIn() {
    List<Finding> findings = analyze(0, "try:\n    work()\nexcept:\n    log()\n");
    assertEquals(1, findings.size());
    Finding f = findings.get(0);
    assertEquals("python", f.skillId);
    assertEquals("app.py", f.file);
    assertEquals(3, f.line);
    assertEquals(4, f.endLine);
    assertFalse(f.evidence.isEmpty() || f.found.isEmpty() || f.why.isEmpty() || f.improvement.isEmpty());
    assertFalse(f.evidence.contains("\n"));
  }

  @Test
  void everyFindingMatchesACheckInThePythonSkill() throws Exception {
    Skill python = SkillLoader.load().stream().filter(s -> s.id().equals("python")).findFirst().orElseThrow();
    String src = """

        def f(a, b=[]):
            try:
                requests.get(a)
            except:
                pass
            if a:
                pass
        """;
    Set<String> seen = new HashSet<>();
    for (Finding f : analyze(1, src)) {
      seen.add(f.checkId);
      Check check = python.check(f.checkId);
      assertNotNull(check, f.checkId);
      assertEquals(Check.KIND_DETERMINISTIC, check.kind());
      assertNotNull(python.lesson(check.lesson()), f.checkId);
    }
    assertEquals(Set.of("bare-except", "swallowed-exception", "mutable-default-argument",
        "request-without-timeout", "high-complexity"), seen);
  }

  @Test
  void otherLanguagesAndEmptyFilesAreSkipped() {
    List<Finding> findings = new PythonAnalyzer(0).analyze(List.of(
        new ChangedFile("a.go", "go", "", "except:"),
        new ChangedFile("empty.py", "python", "", "  \n")));
    assertTrue(findings.isEmpty());
  }

  @Test
  void brokenPythonStillYieldsWhatItCanParse() {
    List<Finding> findings = analyze(0, "def (:\n\ntry:\n    x()\nexcept:\n    y()\n");
    assertEquals(1, linesOf(findings, "bare-except").size());
  }
}
