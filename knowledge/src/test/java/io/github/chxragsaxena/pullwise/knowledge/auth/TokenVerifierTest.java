package io.github.chxragsaxena.pullwise.knowledge.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class TokenVerifierTest {

  static final String SECRET = "0123456789abcdef0123456789abcdef";

  final TokenVerifier verifier = new TokenVerifier(SECRET, "pullwise", "pullwise-knowledge");

  // Good claims that each test can change.
  static Map<String, Object> goodClaims() {
    long now = Instant.now().getEpochSecond();
    Map<String, Object> claims = new LinkedHashMap<>();
    claims.put("iss", "pullwise");
    claims.put("aud", List.of("pullwise-knowledge"));
    claims.put("iat", now);
    claims.put("exp", now + 60);
    claims.put("tenant", "u42");
    claims.put("scopes", List.of("search"));
    return claims;
  }

  // Builds a token by hand so tests can make bad ones.
  static String token(String alg, String secret, Map<String, Object> claims) throws Exception {
    ObjectMapper json = new ObjectMapper();
    Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    String header = b64.encodeToString(json.writeValueAsBytes(Map.of("alg", alg, "typ", "JWT")));
    String payload = b64.encodeToString(json.writeValueAsBytes(claims));
    String signingInput = header + "." + payload;
    if (alg.equals("none")) {
      return signingInput + ".";
    }
    String javaAlg = alg.equals("HS512") ? "HmacSHA512" : "HmacSHA256";
    Mac mac = Mac.getInstance(javaAlg);
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), javaAlg));
    return signingInput + "." + b64.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void acceptsAGoodToken() throws Exception {
    String t = TokenVerifier.issue(SECRET, "pullwise", "pullwise-knowledge", "u42",
        List.of("index", "search"), Duration.ofMinutes(1), Instant.now());
    Claims c = verifier.verify(t);
    assertEquals("u42", c.tenant());
    assertTrue(c.has("index"));
    assertTrue(c.has("search"));
    assertFalse(c.has("admin"));
  }

  @Test
  void acceptsAHandBuiltTokenLikePullWiseSends() throws Exception {
    assertEquals("u42", verifier.verify(token("HS256", SECRET, goodClaims())).tenant());
  }

  @Test
  void rejectsBadTokens() throws Exception {
    long now = Instant.now().getEpochSecond();
    Map<String, String> bad = new LinkedHashMap<>();

    bad.put("signed with another secret", token("HS256", "ffffffffffffffffffffffffffffffff", goodClaims()));
    bad.put("different HMAC algorithm", token("HS512", SECRET, goodClaims()));
    bad.put("alg none", token("none", SECRET, goodClaims()));

    Map<String, Object> c = goodClaims();
    c.put("iat", now - 3600);
    c.put("exp", now - 1800);
    bad.put("expired", token("HS256", SECRET, c));

    c = goodClaims();
    c.put("iss", "someone-else");
    bad.put("wrong issuer", token("HS256", SECRET, c));

    c = goodClaims();
    c.put("aud", List.of("another-service"));
    bad.put("wrong audience", token("HS256", SECRET, c));

    c = goodClaims();
    c.remove("exp");
    bad.put("no expiry", token("HS256", SECRET, c));

    c = goodClaims();
    c.remove("iat");
    bad.put("no issued-at", token("HS256", SECRET, c));

    c = goodClaims();
    c.put("exp", now + 3600);
    bad.put("lives too long", token("HS256", SECRET, c));

    c = goodClaims();
    c.put("tenant", "");
    bad.put("missing tenant", token("HS256", SECRET, c));

    c = goodClaims();
    c.put("tenant", "u42' OR '1'='1");
    bad.put("tenant with odd characters", token("HS256", SECRET, c));

    bad.put("garbage", "not-a-jwt");
    bad.put("empty", "");

    for (Map.Entry<String, String> e : bad.entrySet()) {
      assertThrows(InvalidTokenException.class, () -> verifier.verify(e.getValue()), e.getKey() + " was accepted");
    }
  }

  @Test
  void weakSettingsAreRefused() {
    assertThrows(IllegalArgumentException.class, () -> new TokenVerifier("short", "i", "a"));
    assertThrows(IllegalArgumentException.class, () -> new TokenVerifier(SECRET, "", "a"));
    assertThrows(IllegalArgumentException.class,
        () -> TokenVerifier.issue("short", "i", "a", "t", List.of(), Duration.ofMinutes(1), Instant.now()));
    assertThrows(IllegalArgumentException.class,
        () -> TokenVerifier.issue(SECRET, "i", "a", "t", List.of(), Duration.ofHours(1), Instant.now()));
  }
}
