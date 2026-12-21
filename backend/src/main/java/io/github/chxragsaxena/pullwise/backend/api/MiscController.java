package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.auth.User;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// Health checks and recent-repository suggestions.
@RestController
public class MiscController {

  private static final Logger log = LoggerFactory.getLogger(MiscController.class);
  static final int MAX_RECENT_REPOS = 20;

  private final App app;

  public MiscController(App app) {
    this.app = app;
  }

  @GetMapping("/healthz")
  public Map<String, String> health() {
    return Map.of("status", "ok");
  }

  @GetMapping("/readyz")
  public ResponseEntity<Object> ready() {
    if (!app.store.isReachable()) {
      return ApiErrors.error(503, "not_ready", "The service is not ready.");
    }
    return ResponseEntity.ok(Map.of("status", "ok"));
  }

  // The signed-in user's repositories; anonymous visitors have none.
  @GetMapping("/api/repos/recent")
  public ResponseEntity<Object> recentRepos(HttpServletRequest request) {
    List<String> repos = new ArrayList<>();
    User user = app.user(request);
    if (user != null) {
      try {
        repos.addAll(app.repos.recentRepos(user.id(), MAX_RECENT_REPOS));
      } catch (RuntimeException e) {
        log.error("recent repos request failed", e);
        return ApiErrors.error(500, "internal_error", "Something went wrong.");
      }
    }
    return ResponseEntity.ok(Map.of("repos", repos));
  }
}
