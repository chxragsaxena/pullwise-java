package io.github.chxragsaxena.pullwise.knowledge.auth;

import io.github.chxragsaxena.pullwise.knowledge.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

// Runs before each controller method and checks the bearer token when @RequireScope asks for it.
public class AuthInterceptor implements HandlerInterceptor {

  private static final String CLAIMS = "knowledge.claims";

  private final TokenVerifier verifier;

  public AuthInterceptor(TokenVerifier verifier) {
    this.verifier = verifier;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws ApiException {
    if (!(handler instanceof HandlerMethod)) {
      return true;
    }
    RequireScope required = ((HandlerMethod) handler).getMethodAnnotation(RequireScope.class);
    if (required == null) {
      return true;
    }

    String header = request.getHeader("Authorization");
    if (header == null || !header.startsWith("Bearer ") || header.length() == 7) {
      response.setHeader("WWW-Authenticate", "Bearer");
      throw new ApiException(401, "unauthorized", "A bearer token is required.");
    }

    Claims claims;
    try {
      claims = verifier.verify(header.substring(7));
    } catch (InvalidTokenException e) {
      response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
      throw new ApiException(401, "unauthorized", "The token is invalid or expired.");
    }

    if (!claims.has(required.value())) {
      throw new ApiException(403, "forbidden", "The token does not allow this operation.");
    }
    request.setAttribute(CLAIMS, claims);
    return true;
  }

  // The tenant always comes from here, never from the request body.
  public static Claims claimsOf(HttpServletRequest request) {
    return (Claims) request.getAttribute(CLAIMS);
  }
}
