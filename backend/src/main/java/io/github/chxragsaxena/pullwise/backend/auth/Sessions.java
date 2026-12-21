package io.github.chxragsaxena.pullwise.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

// Random tokens for sessions and the OAuth state. Only a session token's SHA-256 hash is stored.
public class Sessions {

  private static final SecureRandom random = new SecureRandom();

  // 32 random bytes, base64url without padding: the value of the session cookie.
  public static String newToken() {
    return randomText(32);
  }

  // A random value that ties the OAuth callback to the browser that started the login.
  public static String newState() {
    return randomText(24);
  }

  public static byte[] hash(String token) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static String randomText(int bytes) {
    byte[] b = new byte[bytes];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }
}
