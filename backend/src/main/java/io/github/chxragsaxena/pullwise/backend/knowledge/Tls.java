package io.github.chxragsaxena.pullwise.backend.knowledge;

import javax.net.ssl.SSLContext;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreDetails;

// Builds the TLS settings for calling the knowledge service from PEM files.
public class Tls {

  // Trusts only caFile; with a certificate and key it also proves who we are (mutual TLS).
  public static SSLContext clientContext(String certFile, String keyFile, String caFile) {
    PemSslStoreDetails ourCertificate = null;
    if (!certFile.isEmpty()) {
      ourCertificate = PemSslStoreDetails.forCertificate("file:" + certFile).withPrivateKey("file:" + keyFile);
    }
    PemSslStoreDetails trusted = caFile.isEmpty() ? null : PemSslStoreDetails.forCertificate("file:" + caFile);
    return SslBundle.of(new PemSslStoreBundle(ourCertificate, trusted)).createSslContext();
  }
}
