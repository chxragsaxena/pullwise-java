package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import io.github.chxragsaxena.pullwise.backend.rules.InvalidRuleException;
import io.github.chxragsaxena.pullwise.backend.rules.RuleLimitException;
import io.github.chxragsaxena.pullwise.backend.service.BusyException;
import io.github.chxragsaxena.pullwise.backend.service.InvalidPrUrlException;
import io.github.chxragsaxena.pullwise.backend.service.ShuttingDownException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

// Turns exceptions into the standard error body. Internal details are logged, never returned.
@RestControllerAdvice
public class ApiErrors {

  private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Object> api(ApiException e) {
    if (e.retryAfter != null) {
      return ResponseEntity.status(e.status).header("Retry-After", e.retryAfter).body(body(e.code, e.getMessage()));
    }
    return error(e.status, e.code, e.getMessage());
  }

  @ExceptionHandler(InvalidPrUrlException.class)
  public ResponseEntity<Object> invalidPrUrl() {
    return error(400, "invalid_pr_url", "Not a valid GitHub pull request URL.");
  }

  @ExceptionHandler(NotFoundException.class)
  public ResponseEntity<Object> notFound(NotFoundException e) {
    return switch (e.getMessage()) {
      case "finding not found" -> error(404, "finding_not_found", "That finding does not exist.");
      case "rule not found" -> error(404, "rule_not_found", "That rule does not exist.");
      default -> error(404, "review_not_found", "That review does not exist.");
    };
  }

  @ExceptionHandler(BusyException.class)
  public ResponseEntity<Object> busy() {
    return ResponseEntity.status(503).header("Retry-After", "30")
        .body(body("server_busy", "Too many reviews are in progress. Please try again shortly."));
  }

  @ExceptionHandler(ShuttingDownException.class)
  public ResponseEntity<Object> shuttingDown() {
    return error(503, "shutting_down", "The server is restarting. Please try again shortly.");
  }

  @ExceptionHandler(InvalidRuleException.class)
  public ResponseEntity<Object> invalidRule(InvalidRuleException e) {
    return error(400, "invalid_rule", e.getMessage());
  }

  @ExceptionHandler(RuleLimitException.class)
  public ResponseEntity<Object> ruleLimit() {
    return error(409, "limit_reached", "You can have at most 20 standards. Delete one to add another.");
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<Object> methodNotAllowed(HttpRequestMethodNotSupportedException e) {
    Set<String> allowed = new TreeSet<>();
    for (HttpMethod m : e.getSupportedHttpMethods() == null ? Set.<HttpMethod>of() : e.getSupportedHttpMethods()) {
      allowed.add(m.name());
    }
    return ResponseEntity.status(405).header("Allow", String.join(", ", allowed))
        .body(body("method_not_allowed", "That method is not allowed for this endpoint."));
  }

  @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
  public ResponseEntity<Object> noRoute() {
    return error(404, "not_found", "No such endpoint.");
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> anythingElse(Exception e, HttpServletRequest request) {
    log.error("request failed: method={} path={}", request.getMethod(), request.getRequestURI(), e);
    return error(500, "internal_error", "Something went wrong.");
  }

  public static ResponseEntity<Object> error(int status, String code, String message) {
    return ResponseEntity.status(status).body(body(code, message));
  }

  static Map<String, Object> body(String code, String message) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("code", code);
    detail.put("message", message);
    return Map.of("error", detail);
  }
}
