package io.github.chxragsaxena.pullwise.backend.auth;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

// Encrypts GitHub tokens before they are stored: AES-256-GCM, output = 12-byte nonce + ciphertext + tag.
public class TokenEncryptor {

  static final int KEY_BYTES = 32;
  static final int NONCE_BYTES = 12;
  static final int TAG_BITS = 128;

  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  // sessionSecret is SESSION_SECRET: 32 random bytes, base64-encoded.
  public TokenEncryptor(String sessionSecret) {
    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(sessionSecret);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("SESSION_SECRET is not valid base64");
    }
    if (raw.length != KEY_BYTES) {
      throw new IllegalArgumentException("SESSION_SECRET must decode to 32 bytes, got " + raw.length);
    }
    this.key = new SecretKeySpec(raw, "AES");
  }

  public byte[] encrypt(String plaintext) throws Exception {
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
    byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

    byte[] out = new byte[NONCE_BYTES + sealed.length];
    System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
    System.arraycopy(sealed, 0, out, NONCE_BYTES, sealed.length);
    return out;
  }

  public String decrypt(byte[] data) throws Exception {
    if (data.length < NONCE_BYTES) {
      throw new IllegalArgumentException("ciphertext too short");
    }
    byte[] nonce = Arrays.copyOfRange(data, 0, NONCE_BYTES);
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
    byte[] plain = cipher.doFinal(data, NONCE_BYTES, data.length - NONCE_BYTES);
    return new String(plain, StandardCharsets.UTF_8);
  }
}
