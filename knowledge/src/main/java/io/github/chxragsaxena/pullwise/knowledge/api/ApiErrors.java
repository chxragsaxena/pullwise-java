package io.github.chxragsaxena.pullwise.knowledge.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

// Turns exceptions into the standard error body. Internal details are logged, never returned.
@RestControllerAdvice
public class ApiErrors {

  private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Object> handleApiException(ApiException e) {
    return error(e.status, e.code, e.getMessage());
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> handleAnythingElse(Exception e, HttpServletRequest request) {
    log.error("internal error request_id={} path={}", RequestFilter.requestId(request), request.getRequestURI(), e);
    return error(500, "internal_error", "Something went wrong.");
  }

  public static ResponseEntity<Object> error(int status, String code, String message) {
    Map<String, Object> body = Map.of("error", Map.of("code", code, "message", message));
    return ResponseEntity.status(status).body(body);
  }
}
