package io.github.chxragsaxena.pullwise.knowledge.auth;

import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import javax.crypto.SecretKey;

// Checks the short-lived HS256 tokens that PullWise signs with the shared secret.
public class TokenVerifier {

  public static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
  public static final int MIN_SECRET_BYTES = 32;
  private static final long CLOCK_LEEWAY_SECONDS = 5;

  private final SecretKey key;
  private final String issuer;
  private final String audience;

  public TokenVerifier(String secret, String issuer, String audience) {
    byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException("jwt secret must be at least 32 bytes");
    }
    if (issuer.isEmpty() || audience.isEmpty()) {
      throw new IllegalArgumentException("jwt issuer and audience are required");
    }
    this.key = Keys.hmacShaKeyFor(bytes);
    this.issuer = issuer;
    this.audience = audience;
  }

  // Returns the token's claims, or throws InvalidTokenException if anything is wrong with it.
  public Claims verify(String token) throws InvalidTokenException {
    Jws<io.jsonwebtoken.Claims> jws;
    try {
      jws = Jwts.parser()
          .verifyWith(key)
          .requireIssuer(issuer)
          .requireAudience(audience)
          .clockSkewSeconds(CLOCK_LEEWAY_SECONDS)
          .build()
          .parseSignedClaims(token);
    } catch (RuntimeException e) {
      throw new InvalidTokenException("invalid token: " + e.getMessage());
    }

    // Only HS256 is allowed, whatever the token's header says.
    if (!"HS256".equals(jws.getHeader().getAlgorithm())) {
      throw new InvalidTokenException("invalid token: algorithm must be HS256");
    }

    io.jsonwebtoken.Claims body = jws.getPayload();
    Date issuedAt = body.getIssuedAt();
    Date expiresAt = body.getExpiration();
    if (issuedAt == null || expiresAt == null) {
      throw new InvalidTokenException("invalid token: iat and exp are required");
    }
    Instant latestAllowed = Instant.now().plusSeconds(CLOCK_LEEWAY_SECONDS);
    if (issuedAt.toInstant().isAfter(latestAllowed)) {
      throw new InvalidTokenException("invalid token: issued in the future");
    }
    Duration lifetime = Duration.between(issuedAt.toInstant(), expiresAt.toInstant());
    if (lifetime.compareTo(MAX_LIFETIME) > 0) {
      throw new InvalidTokenException("invalid token: lifetime too long");
    }

    Object tenant = body.get("tenant");
    if (!(tenant instanceof String) || !((String) tenant).matches("[A-Za-z0-9_-]{1,64}")) {
      throw new InvalidTokenException("invalid token: bad tenant");
    }

    List<String> scopes = new ArrayList<>();
    Object rawScopes = body.get("scopes");
    if (rawScopes instanceof List) {
      for (Object scope : (List<?>) rawScopes) {
        scopes.add(String.valueOf(scope));
      }
    } else if (rawScopes != null) {
      throw new InvalidTokenException("invalid token: scopes must be a list");
    }

    return new Claims((String) tenant, scopes);
  }

  // Makes a signed token the way PullWise does; used by the tests.
  public static String issue(String secret, String issuer, String audience, String tenant,
      List<String> scopes, Duration ttl, Instant now) {
    byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException("jwt secret must be at least 32 bytes");
    }
    if (ttl.isZero() || ttl.isNegative() || ttl.compareTo(MAX_LIFETIME) > 0) {
      throw new IllegalArgumentException("token ttl must be between 0 and 5 minutes");
    }
    return Jwts.builder()
        .issuer(issuer)
        .audience().add(audience).and()
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(ttl)))
        .claim("tenant", tenant)
        .claim("scopes", scopes)
        .signWith(Keys.hmacShaKeyFor(bytes), Jwts.SIG.HS256)
        .compact();
  }
}
