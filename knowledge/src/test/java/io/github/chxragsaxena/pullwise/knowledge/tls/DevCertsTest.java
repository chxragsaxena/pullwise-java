package io.github.chxragsaxena.pullwise.knowledge.tls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DevCertsTest {

  @TempDir Path dir;

  @Test
  void writesLoadableKeysAndCertificatesSignedByTheCa() throws Exception {
    DevCerts.generate(dir, List.of("localhost", "127.0.0.1"));

    for (String name : List.of("server-key.pem", "client-key.pem")) {
      String pem = Files.readString(dir.resolve(name));
      assertTrue(pem.startsWith("-----BEGIN PRIVATE KEY-----"), name);
      String base64 = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
      KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }

    X509Certificate ca = load(dir.resolve("ca.pem"));
    X509Certificate server = load(dir.resolve("server.pem"));
    X509Certificate client = load(dir.resolve("client.pem"));
    server.verify(ca.getPublicKey());
    client.verify(ca.getPublicKey());
    assertEquals(2, server.getSubjectAlternativeNames().size());
  }

  static X509Certificate load(Path file) throws Exception {
    byte[] bytes = Files.readAllBytes(file);
    return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(bytes));
  }
}
