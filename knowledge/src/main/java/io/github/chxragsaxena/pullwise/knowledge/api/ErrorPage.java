package io.github.chxragsaxena.pullwise.knowledge.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Replaces Spring's default error page so even low-level errors use our JSON shape.
@RestController
public class ErrorPage implements ErrorController {

  @RequestMapping("/error")
  public ResponseEntity<Object> error(HttpServletRequest request) {
    Object status = request.getAttribute("jakarta.servlet.error.status_code");
    if (status instanceof Integer code && code == 413) {
      return ApiErrors.error(413, "too_large", "The request body is too large.");
    }
    if (status instanceof Integer code && code >= 400 && code < 500) {
      return ApiErrors.error(code, "invalid_request", "The request could not be handled.");
    }
    if (status == null) {
      return ApiErrors.error(404, "not_found", "No such route.");
    }
    return ApiErrors.error(500, "internal_error", "Something went wrong.");
  }
}
