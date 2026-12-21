package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.rules.RuleSkills;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

// A signed-in user's own review standards.
@RestController
public class RuleController {

  // The longest rule is about 1.2 KB.
  static final int MAX_RULE_BODY = 8 << 10;

  private final App app;

  public RuleController(App app) {
    this.app = app;
  }

  record RuleBody(String title, String instructions, String severity, Boolean enabled) {}

  @GetMapping("/api/rules")
  public Map<String, Object> list(HttpServletRequest request) {
    List<Object> out = new ArrayList<>();
    for (Rule r : app.rules.listRules(userId(request))) {
      out.add(Dtos.rule(r));
    }
    return Map.of("rules", out);
  }

  @PostMapping("/api/rules")
  public ResponseEntity<Object> create(HttpServletRequest request) {
    String uid = userId(request);
    Rule rule = RuleSkills.validate(readRule(request));
    return ResponseEntity.status(201).body(Dtos.rule(app.rules.createRule(uid, rule, RuleSkills.MAX_PER_USER)));
  }

  @PutMapping("/api/rules/{id}")
  public Map<String, Object> update(@PathVariable String id, HttpServletRequest request) {
    String uid = userId(request);
    Rule rule = RuleSkills.validate(readRule(request));
    return Dtos.rule(app.rules.updateRule(uid, id, rule));
  }

  @DeleteMapping("/api/rules/{id}")
  public ResponseEntity<Object> delete(@PathVariable String id, HttpServletRequest request) {
    app.rules.deleteRule(userId(request), id);
    return ResponseEntity.noContent().build();
  }

  // The signed-in user's id, or a 401.
  private String userId(HttpServletRequest request) {
    User user = app.user(request);
    if (user == null) {
      throw new ApiException(401, "unauthorized", "Sign in to manage your standards.");
    }
    return user.id();
  }

  // A missing "enabled" means on.
  private static Rule readRule(HttpServletRequest request) {
    RuleBody body = JsonBody.read(request, MAX_RULE_BODY, RuleBody.class);
    boolean enabled = body.enabled() == null || body.enabled();
    return new Rule("", body.title(), body.instructions(), body.severity(), enabled);
  }
}
