package io.github.chxragsaxena.pullwise.knowledge.tls;

import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

// Writes throwaway development certificates for mutual TLS (not for production).
public class DevCerts {

  static final Duration VALIDITY = Duration.ofDays(365);

  // Usage: devcerts [-out certs] [-hosts localhost,127.0.0.1,knowledge]
  public static int run(String[] args) {
    String out = "certs";
    String hosts = "localhost,127.0.0.1,knowledge";
    for (int i = 0; i + 1 < args.length; i += 2) {
      if (args[i].equals("-out")) {
        out = args[i + 1];
      } else if (args[i].equals("-hosts")) {
        hosts = args[i + 1];
      }
    }
    try {
      generate(Path.of(out), List.of(hosts.split(",")));
      System.out.println("wrote ca.pem, server.pem, server-key.pem, client.pem, client-key.pem to " + out);
      return 0;
    } catch (Exception e) {
      System.err.println("devcerts: " + e.getMessage());
      return 1;
    }
  }

  // Makes a CA, then a server and a client certificate signed by it.
  public static void generate(Path dir, List<String> hosts) throws Exception {
    Files.createDirectories(dir);

    KeyPair caKeys = newKeyPair();
    X500Name caName = new X500Name("CN=pullwise dev CA");
    X509v3CertificateBuilder ca = builder(caName, caName, caKeys);
    ca.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
    ca.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign));
    X509Certificate caCert = sign(ca, caKeys.getPrivate());
    writePem(dir.resolve("ca.pem"), caCert);

    KeyPair serverKeys = newKeyPair();
    X509v3CertificateBuilder server = builder(caName, new X500Name("CN=pullwise-knowledge"), serverKeys);
    server.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
    server.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
    server.addExtension(Extension.subjectAlternativeName, false, alternativeNames(hosts));
    writePem(dir.resolve("server.pem"), sign(server, caKeys.getPrivate()));
    writePem(dir.resolve("server-key.pem"), serverKeys.getPrivate());

    KeyPair clientKeys = newKeyPair();
    X509v3CertificateBuilder client = builder(caName, new X500Name("CN=pullwise-worker"), clientKeys);
    client.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
    client.addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth));
    writePem(dir.resolve("client.pem"), sign(client, caKeys.getPrivate()));
    writePem(dir.resolve("client-key.pem"), clientKeys.getPrivate());
  }

  static KeyPair newKeyPair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(new ECGenParameterSpec("secp256r1"));
    return generator.generateKeyPair();
  }

  static X509v3CertificateBuilder builder(X500Name issuer, X500Name subject, KeyPair keys) {
    Instant now = Instant.now();
    BigInteger serial = new BigInteger(120, new SecureRandom());
    return new JcaX509v3CertificateBuilder(issuer, serial, Date.from(now.minusSeconds(60)),
        Date.from(now.plus(VALIDITY)), subject, keys.getPublic());
  }

  static GeneralNames alternativeNames(List<String> hosts) {
    List<GeneralName> names = new ArrayList<>();
    for (String host : hosts) {
      boolean isIp = host.matches("[0-9.]+") || host.contains(":");
      names.add(new GeneralName(isIp ? GeneralName.iPAddress : GeneralName.dNSName, host));
    }
    return new GeneralNames(names.toArray(new GeneralName[0]));
  }

  static X509Certificate sign(X509v3CertificateBuilder builder, PrivateKey caKey) throws Exception {
    return new JcaX509CertificateConverter().getCertificate(
        builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(caKey)));
  }

  static void writePem(Path file, Object value) throws Exception {
    if (value instanceof PrivateKey key) {
      // PKCS#8 ("PRIVATE KEY") names the curve, so every TLS library can read it.
      String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded());
      Files.writeString(file, "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n");
      return;
    }
    StringWriter text = new StringWriter();
    try (JcaPEMWriter pem = new JcaPEMWriter(text)) {
      pem.writeObject(value);
    }
    Files.writeString(file, text.toString());
  }
}
