package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.ask.AskService;
import io.github.chxragsaxena.pullwise.backend.auth.AuthService;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.config.Settings;
import io.github.chxragsaxena.pullwise.backend.service.ReviewService;
import io.github.chxragsaxena.pullwise.backend.store.RepoHistoryStore;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Everything the controllers use, wired once at startup. auth and ask may be null when not configured.
public class App {

  private static final Logger log = LoggerFactory.getLogger(App.class);

  public static final String SESSION_COOKIE = "pullwise_session";
  public static final String STATE_COOKIE = "pullwise_oauth_state";

  public final Settings settings;
  public final ReviewService reviews;
  public final ReviewStore store;
  public final RuleStore rules;
  public final RepoHistoryStore repos;
  public final AuthService auth;
  public final AskService ask;
  public final Limiter createLimit;
  public final Limiter askLimit;
  // Set when the server begins shutting down, to end open event streams.
  public final AtomicBoolean closing = new AtomicBoolean();

  public App(Settings settings, ReviewService reviews, ReviewStore store, RuleStore rules, RepoHistoryStore repos,
      AuthService auth, AskService ask) {
    this.settings = settings;
    this.reviews = reviews;
    this.store = store;
    this.rules = rules;
    this.repos = repos;
    this.auth = auth;
    this.ask = ask;
    this.createLimit = Limiter.of(settings.createRatePerMinute, settings.createBurst);
    this.askLimit = Limiter.of(settings.askRatePerMinute, settings.askBurst);
  }

  // Called on shutdown after the web server stops: waits up to 30 seconds for running reviews.
  public void shutdown() throws InterruptedException {
    reviews.close(java.time.Duration.ofSeconds(30));
  }

  // The signed-in user for the request's session cookie, or null.
  public User user(HttpServletRequest request) {
    String token = cookie(request, SESSION_COOKIE);
    if (auth == null || token == null) {
      return null;
    }
    try {
      return auth.currentUser(token);
    } catch (RuntimeException e) {
      return null;
    }
  }

  // The user's id as the stores take it, or null when signed out.
  public static Long viewerId(User user) {
    return user == null ? null : Long.valueOf(user.id());
  }

  // The user's GitHub token, or null to use the server's own token.
  public String githubToken(User user) {
    if (user == null) {
      return null;
    }
    try {
      return auth.userGitHubToken(user.id());
    } catch (AuthService.TokenExpiredException e) {
      log.info("github token expired; continuing without it: user={}", user.id());
    } catch (Exception e) {
      log.warn("could not load github token; continuing without it: user={}: {}", user.id(), e.getMessage());
    }
    return null;
  }

  // Notes that a signed-in user used a repository; a failure is logged and never fails the request.
  public void rememberRepo(User user, String repo) {
    if (user == null || repo == null || repo.isEmpty()) {
      return;
    }
    try {
      repos.rememberRepo(user.id(), repo.toLowerCase(Locale.ROOT));
    } catch (RuntimeException e) {
      log.warn("could not remember a repository for suggestions: user={}: {}", user.id(), e.getMessage());
    }
  }

  // Throws 429 when the client is over the limit.
  public static void checkLimit(Limiter limiter, HttpServletRequest request, String message) {
    if (limiter == null) {
      return;
    }
    var wait = limiter.allow(request.getRemoteAddr());
    if (wait != null) {
      throw new ApiException(429, "rate_limited", message, Limiter.retryAfter(wait));
    }
  }

  public static String cookie(HttpServletRequest request, String name) {
    if (request.getCookies() == null) {
      return null;
    }
    for (Cookie c : request.getCookies()) {
      if (c.getName().equals(name)) {
        return c.getValue();
      }
    }
    return null;
  }
}
