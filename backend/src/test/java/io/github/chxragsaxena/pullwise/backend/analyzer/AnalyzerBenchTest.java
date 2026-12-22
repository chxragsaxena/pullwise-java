package io.github.chxragsaxena.pullwise.backend.analyzer;

import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

// How fast each analyzer reads a large real file; set BENCH_GO, BENCH_TS and BENCH_PY to file paths.
class AnalyzerBenchTest {

  static void bench(String env, String language, StaticAnalyzer analyzer) throws Exception {
    String path = System.getenv(env);
    Assumptions.assumeTrue(path != null && !path.isEmpty(), "set " + env);
    String content = Files.readString(Path.of(path));
    int lines = content.split("\n", -1).length;
    List<ChangedFile> files = List.of(new ChangedFile(path, language, "", content));

    // Warm up the JIT first, as Go's benchmark loop effectively does.
    for (int i = 0; i < 30; i++) {
      analyzer.analyze(files);
    }
    int runs = 100;
    long start = System.nanoTime();
    for (int i = 0; i < runs; i++) {
      analyzer.analyze(files);
    }
    double ms = (System.nanoTime() - start) / 1e6 / runs;
    System.out.printf("%s: %d lines, %.1f ms per file, %.0f lines/s%n", env, lines, ms, lines / (ms / 1000));
  }

  // Splits the time into parsing and walking, to show where it goes.
  static void stages(String env, org.treesitter.TSLanguage language) throws Exception {
    String path = System.getenv(env);
    Assumptions.assumeTrue(path != null && !path.isEmpty(), "set " + env);
    String content = Files.readString(Path.of(path));
    int runs = 30;
    long parse = 0;
    long walk = 0;
    int[] nodes = {0};
    for (int i = 0; i < runs + 10; i++) {
      long t0 = System.nanoTime();
      try (SyntaxTree src = new SyntaxTree(language, content, path, "x")) {
        long t1 = System.nanoTime();
        nodes[0] = 0;
        SyntaxTree.walk(src.root(), n -> nodes[0]++);
        long t2 = System.nanoTime();
        if (i >= 10) {
          parse += t1 - t0;
          walk += t2 - t1;
        }
      }
    }
    System.out.printf("%s stages: parse %.1f ms, walk %.1f ms over %d named nodes%n",
        env, parse / 1e6 / runs, walk / 1e6 / runs, nodes[0]);
  }

  @Test
  void stagesOfEachLanguage() throws Exception {
    stages("BENCH_GO", new org.treesitter.TreeSitterGo());
    stages("BENCH_TS", new org.treesitter.TreeSitterTypescript());
    stages("BENCH_PY", new org.treesitter.TreeSitterPython());
  }

  @Test
  void goAnalyzer() throws Exception {
    bench("BENCH_GO", "go", new GoAnalyzer(0));
  }

  @Test
  void typeScriptAnalyzer() throws Exception {
    bench("BENCH_TS", "typescript", new TypeScriptAnalyzer(0));
  }

  @Test
  void pythonAnalyzer() throws Exception {
    bench("BENCH_PY", "python", new PythonAnalyzer(0));
  }
}
