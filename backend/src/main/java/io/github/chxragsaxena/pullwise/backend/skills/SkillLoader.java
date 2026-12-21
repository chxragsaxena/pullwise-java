package io.github.chxragsaxena.pullwise.backend.skills;

import io.github.chxragsaxena.pullwise.backend.review.Severity;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.yaml.snakeyaml.Yaml;

// Loads every skills/*/skill.yaml (and its lessons) bundled in the app, validated and sorted by id.
public class SkillLoader {

  static final Set<String> ANALYZERS = Set.of("semgrep", "treesitter", "metric", "goast", "tsast", "pyast");

  public static List<Skill> load() throws Exception {
    PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
    List<Skill> skills = new ArrayList<>();
    Set<String> ids = new HashSet<>();

    for (Resource yamlFile : resolver.getResources("classpath*:skills/*/skill.yaml")) {
      // ".../skills/go/skill.yaml" -> "go"
      String[] parts = yamlFile.getURL().toString().split("/");
      String folder = parts[parts.length - 2];

      Map<String, String> lessons = new HashMap<>();
      for (Resource lesson : resolver.getResources("classpath*:skills/" + folder + "/lessons/*.md")) {
        String file = lesson.getFilename();
        lessons.put(file.substring(0, file.length() - 3), read(lesson));
      }

      Skill skill = parse(read(yamlFile), lessons);
      String problem = validate(skill);
      if (problem != null) {
        throw new IllegalStateException("skills/" + folder + "/skill.yaml: " + problem);
      }
      if (!ids.add(skill.id())) {
        throw new IllegalStateException("skill id " + skill.id() + " is used twice");
      }
      skills.add(skill);
    }
    skills.sort(Comparator.comparing(Skill::id));
    return skills;
  }

  // Builds a skill from YAML text; lessons are already read.
  @SuppressWarnings("unchecked")
  static Skill parse(String yamlText, Map<String, String> lessons) {
    Map<String, Object> y = new Yaml().load(yamlText);
    List<Check> checks = new ArrayList<>();
    for (Map<String, Object> c : (List<Map<String, Object>>) y.getOrDefault("checks", List.of())) {
      checks.add(new Check(str(c, "id"), str(c, "title"), str(c, "kind"), str(c, "analyzer"),
          ((Number) c.getOrDefault("threshold", 0)).intValue(), str(c, "severity"), str(c, "lesson")));
    }
    return new Skill(str(y, "id"), str(y, "name"), ((Number) y.getOrDefault("version", 0)).intValue(),
        (List<String>) y.getOrDefault("languages", List.of()), str(y, "description").strip(), checks, lessons);
  }

  // Returns what is wrong with a skill, or null if it is valid.
  static String validate(Skill s) {
    if (s.id().isEmpty() || s.name().isEmpty()) {
      return "skill needs an id and a name";
    }
    if (s.version() < 1) {
      return "version must be at least 1";
    }
    if (s.languages().isEmpty()) {
      return "skill must list at least one language";
    }
    if (s.checks().isEmpty()) {
      return "skill must define at least one check";
    }
    Set<String> checkIds = new HashSet<>();
    for (Check c : s.checks()) {
      String where = "check " + c.id() + ": ";
      if (c.id().isEmpty() || c.title().isEmpty()) {
        return where + "needs an id and a title";
      }
      if (!Severity.isValid(c.severity())) {
        return where + "invalid severity " + c.severity();
      }
      if (c.kind().equals(Check.KIND_DETERMINISTIC)) {
        if (!ANALYZERS.contains(c.analyzer())) {
          return where + "deterministic checks need a known analyzer, got " + c.analyzer();
        }
        if (c.analyzer().equals("metric") && c.threshold() < 1) {
          return where + "metric checks need a threshold";
        }
      } else if (c.kind().equals(Check.KIND_AI)) {
        if (!c.analyzer().isEmpty()) {
          return where + "ai checks must not set an analyzer";
        }
      } else {
        return where + "invalid kind " + c.kind();
      }
      if (c.lesson().isEmpty() || !s.lessons().containsKey(c.lesson())) {
        return where + "missing lesson " + c.lesson();
      }
      if (!checkIds.add(c.id())) {
        return "check id " + c.id() + " is duplicated";
      }
    }
    return null;
  }

  // The complexity threshold of a skill's high-complexity check, or 0.
  public static int complexityThreshold(List<Skill> skills, String skillId) {
    for (Skill s : skills) {
      if (s.id().equals(skillId) && s.check("high-complexity") != null) {
        return s.check("high-complexity").threshold();
      }
    }
    return 0;
  }

  // Reads a text file bundled with the app, e.g. "skills/system_prompt.md".
  public static String readBundled(String path) throws Exception {
    Resource r = new PathMatchingResourcePatternResolver().getResource("classpath:" + path);
    return read(r);
  }

  private static String read(Resource r) throws Exception {
    try (InputStream in = r.getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String str(Map<String, Object> map, String key) {
    Object v = map.get(key);
    return v == null ? "" : v.toString();
  }
}
