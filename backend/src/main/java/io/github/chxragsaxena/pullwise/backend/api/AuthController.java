package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.auth.AuthService;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// GitHub login, the current user, and logout.
@RestController
public class AuthController {

  private static final Logger log = LoggerFactory.getLogger(AuthController.class);
  static final Duration STATE_COOKIE_AGE = Duration.ofMinutes(5);

  private final App app;

  public AuthController(App app) {
    this.app = app;
  }

  @GetMapping("/auth/github/login")
  public ResponseEntity<Object> login() {
    if (app.auth == null) {
      throw new ApiException(503, "auth_disabled", "GitHub login is not configured on this server.");
    }
    AuthService.LoginStart start = app.auth.login();
    return ResponseEntity.status(302)
        .header(HttpHeaders.SET_COOKIE, cookie(App.STATE_COOKIE, start.state(), STATE_COOKIE_AGE).toString())
        .header(HttpHeaders.LOCATION, start.redirectUrl())
        .build();
  }

  // Completes the login GitHub redirected back from.
  @GetMapping("/auth/github/callback")
  public ResponseEntity<Object> callback(@RequestParam(required = false) String code,
      @RequestParam(required = false) String state, @RequestParam(required = false) String error,
      HttpServletRequest request) {
    if (app.auth == null) {
      throw new ApiException(404, "not_found", "No such endpoint.");
    }
    // The state cookie is one-time use: clear it regardless of outcome.
    String wantState = App.cookie(request, App.STATE_COOKIE);
    String clearState = clear(App.STATE_COOKIE);

    if (error != null && !error.isEmpty()) {
      return withCookie(400, clearState, "oauth_denied", "GitHub login was not completed: " + error);
    }
    if (code == null || code.isEmpty()) {
      return withCookie(400, clearState, "invalid_request", "Missing authorization code.");
    }

    AuthService.NewSession session;
    try {
      session = app.auth.callback(code, state == null ? "" : state, wantState);
    } catch (AuthService.StateMismatchException e) {
      return withCookie(400, clearState, "invalid_state", "Login request expired or was tampered with. Please try again.");
    } catch (Exception e) {
      log.error("github oauth callback failed", e);
      return withCookie(500, clearState, "internal_error", "Login failed. Please try again.");
    }

    Duration age = Duration.between(Instant.now(), session.expiresAt());
    return ResponseEntity.status(302)
        .header(HttpHeaders.SET_COOKIE, clearState)
        .header(HttpHeaders.SET_COOKIE, cookie(App.SESSION_COOKIE, session.token(), age).toString())
        .header(HttpHeaders.LOCATION, app.settings.frontendUrl)
        .build();
  }

  @GetMapping("/auth/me")
  public Map<String, Object> me(HttpServletRequest request) {
    User user = app.user(request);
    Map<String, Object> out = new HashMap<>();
    out.put("user", user == null ? null : Dtos.user(user));
    return out;
  }

  // Ends the current session, if any, and always clears the cookie.
  @PostMapping("/auth/logout")
  public ResponseEntity<Object> logout(HttpServletRequest request) {
    String token = App.cookie(request, App.SESSION_COOKIE);
    if (app.auth != null && token != null) {
      try {
        app.auth.logout(token);
      } catch (RuntimeException e) {
        log.warn("logout failed: {}", e.getMessage());
      }
    }
    return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, clear(App.SESSION_COOKIE)).body(Map.of("status", "ok"));
  }

  private ResponseCookie cookie(String name, String value, Duration maxAge) {
    return ResponseCookie.from(name, value).path("/").maxAge(maxAge).httpOnly(true).sameSite("Lax")
        .secure(app.settings.secureCookies).build();
  }

  private static String clear(String name) {
    return ResponseCookie.from(name, "").path("/").maxAge(0).build().toString();
  }

  private static ResponseEntity<Object> withCookie(int status, String setCookie, String code, String message) {
    return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE, setCookie).body(ApiErrors.body(code, message));
  }
}
