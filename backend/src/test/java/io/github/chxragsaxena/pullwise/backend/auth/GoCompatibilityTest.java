package io.github.chxragsaxena.pullwise.backend.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

// Values produced by the Go server's code, so a database it filled keeps working.
class GoCompatibilityTest {

  static final String SECRET = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

  @Test
  void decryptsATokenTheGoServerEncrypted() throws Exception {
    byte[] fromGo = Base64.getDecoder().decode("Zml4ZWQtbm9uY2UhIEh1s2mFTcRBh4CdjG+Md9m4XCbr7o/UEplk4Z7hdOY=");
    assertEquals("gho_exampletoken", new TokenEncryptor(SECRET).decrypt(fromGo));
  }

  @Test
  void encryptThenDecryptRoundTrips() throws Exception {
    TokenEncryptor enc = new TokenEncryptor(SECRET);
    assertEquals("gho_abc", enc.decrypt(enc.encrypt("gho_abc")));
  }

  @Test
  void wrongKeyFails() throws Exception {
    byte[] sealed = new TokenEncryptor(SECRET).encrypt("gho_abc");
    String other = Base64.getEncoder().encodeToString(new byte[32]);
    assertThrows(Exception.class, () -> new TokenEncryptor(other).decrypt(sealed));
  }

  @Test
  void sessionHashMatchesGo() {
    assertEquals("c101e911469c969171040b50d70543313cf968fdef5bacc780776f8fb399ab36",
        HexFormat.of().formatHex(Sessions.hash("session-token")));
  }
}
