package io.github.chxragsaxena.pullwise.backend.lang;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

// Detects the programming language of a file from its extension. Ids match skill.yaml "languages".
public class Languages {

  public static final String GO = "go";
  public static final String TYPESCRIPT = "typescript";
  public static final String PYTHON = "python";

  // Source code only; data and markup files are not reviewed.
  static final Map<String, String> BY_EXTENSION = Map.ofEntries(
      Map.entry(".go", GO),
      Map.entry(".ts", TYPESCRIPT), Map.entry(".tsx", TYPESCRIPT), Map.entry(".mts", TYPESCRIPT), Map.entry(".cts", TYPESCRIPT),
      Map.entry(".js", "javascript"), Map.entry(".jsx", "javascript"), Map.entry(".mjs", "javascript"), Map.entry(".cjs", "javascript"),
      Map.entry(".py", PYTHON),
      Map.entry(".java", "java"),
      Map.entry(".kt", "kotlin"),
      Map.entry(".scala", "scala"),
      Map.entry(".rb", "ruby"),
      Map.entry(".php", "php"),
      Map.entry(".rs", "rust"),
      Map.entry(".c", "c"),
      Map.entry(".cc", "cpp"), Map.entry(".cpp", "cpp"), Map.entry(".cxx", "cpp"), Map.entry(".hpp", "cpp"),
      Map.entry(".cs", "csharp"),
      Map.entry(".swift", "swift"));

  // The language of a file, or "" if it is not one we review.
  public static String detect(String path) {
    String name = path.substring(path.lastIndexOf('/') + 1);
    int dot = name.lastIndexOf('.');
    if (dot < 0) {
      return "";
    }
    return BY_EXTENSION.getOrDefault(name.substring(dot), "");
  }

  // Every language id we recognise, sorted.
  public static List<String> all() {
    return List.copyOf(new TreeSet<>(BY_EXTENSION.values()));
  }
}
