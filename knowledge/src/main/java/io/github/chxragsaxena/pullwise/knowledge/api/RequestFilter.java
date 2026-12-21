package io.github.chxragsaxena.pullwise.knowledge.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

// Runs around every request: request id, safe response headers and one log line.
public class RequestFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(RequestFilter.class);
  private static final String REQUEST_ID = "knowledge.requestId";
  private static final SecureRandom random = new SecureRandom();

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    long started = System.currentTimeMillis();

    // Keep the caller's X-Request-ID if it is well formed, otherwise make one.
    String id = request.getHeader("X-Request-ID");
    if (id == null || !id.matches("[A-Za-z0-9._-]{1,64}")) {
      byte[] bytes = new byte[8];
      random.nextBytes(bytes);
      id = HexFormat.of().formatHex(bytes);
    }
    request.setAttribute(REQUEST_ID, id);
    response.setHeader("X-Request-ID", id);
    response.setHeader("Cache-Control", "no-store");
    response.setHeader("X-Content-Type-Options", "nosniff");

    try {
      chain.doFilter(request, response);
    } finally {
      // Never log headers or bodies: they carry tokens and source code.
      log.info("request request_id={} method={} path={} status={} duration_ms={}", id, request.getMethod(),
          request.getRequestURI(), response.getStatus(), System.currentTimeMillis() - started);
    }
  }

  public static String requestId(HttpServletRequest request) {
    Object id = request.getAttribute(REQUEST_ID);
    return id == null ? "" : id.toString();
  }
}
