package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.ai.GroqApiException;
import io.github.chxragsaxena.pullwise.backend.ask.AskService;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.github.GitHubException;
import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

// Questions about a repository, answered from its indexed code.
@RestController
public class AskController {

  private static final Logger log = LoggerFactory.getLogger(AskController.class);
  // A question plus up to six earlier turns.
  static final int MAX_ASK_BODY = 64 << 10;

  private final App app;

  public AskController(App app) {
    this.app = app;
  }

  record AskBody(String repo, String reviewId, String question, List<AskService.Turn> history) {}

  @PostMapping("/api/ask")
  public ResponseEntity<Object> ask(HttpServletRequest request) {
    App.checkLimit(app.askLimit, request, "You are asking too fast. Please wait a moment.");
    AskBody body = JsonBody.read(request, MAX_ASK_BODY, AskBody.class);
    AskService.Request req = new AskService.Request(body.repo(), body.reviewId(), body.question(), body.history());

    User user = app.user(request);
    AskService.Answer got;
    try {
      got = app.ask.ask(req, app.githubToken(user), App.viewerId(user));
    } catch (Exception e) {
      return error(e, request);
    }
    app.rememberRepo(user, got.repo());

    List<Object> sources = new ArrayList<>();
    for (AskService.Source s : got.sources()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("n", s.n());
      m.put("path", s.path());
      m.put("startLine", s.startLine());
      m.put("endLine", s.endLine());
      m.put("url", s.url());
      m.put("snippet", s.snippet());
      sources.add(m);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("answer", got.text());
    out.put("repo", got.repo());
    out.put("indexedRef", got.indexedRef());
    out.put("sources", sources);
    return ResponseEntity.ok(out);
  }

  private static ResponseEntity<Object> error(Exception e, HttpServletRequest request) {
    if (e instanceof AskService.InvalidException) {
      return ApiErrors.error(400, "invalid_request", e.getMessage());
    }
    if (e instanceof AskService.UnavailableException) {
      return ApiErrors.error(503, "ask_unavailable", "Asking questions is not set up on this server.");
    }
    if (e instanceof AskService.RepoNotFoundException) {
      return ApiErrors.error(404, "repo_not_found", "Repository not found. If it is private, sign in with GitHub first.");
    }
    if (e instanceof AskService.NoSourceException) {
      return ApiErrors.error(422, "no_source", "That repository has no source files in a language we read.");
    }
    if (e instanceof NotFoundException) {
      return ApiErrors.error(404, "review_not_found", "That review does not exist.");
    }
    if (e instanceof GitHubException g && g.rateLimited) {
      return ApiErrors.error(429, "github_rate_limited", "GitHub's rate limit was reached. Please try again in a few minutes.");
    }
    if (e instanceof GroqApiException g && g.status == 429) {
      return ApiErrors.error(429, "ai_busy", "The AI is busy right now. Please try again in a minute.");
    }
    if (e instanceof HttpTimeoutException) {
      return ApiErrors.error(504, "timeout", "Preparing the repository took too long. Please try again.");
    }
    log.error("ask failed: path={}", request.getRequestURI(), e);
    return ApiErrors.error(502, "ask_failed", "Could not answer that right now. Please try again.");
  }
}
