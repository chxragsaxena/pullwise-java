package io.github.chxragsaxena.pullwise.knowledge.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// All settings, read from environment variables with the same names as the Go service.
public class KnowledgeConfig {

  public static final int MIN_SECRET_BYTES = 32;

  public String addr;
  public String databaseUrl;
  public String databaseSchema;
  public String cohereKey;
  public String jwtSecret;
  public String jwtIssuer;
  public String jwtAudience;
  public String tlsCertFile;
  public String tlsKeyFile;
  public String tlsClientCaFile;

  // Reads every setting and reports all problems together.
  public static KnowledgeConfig load(Map<String, String> env) {
    KnowledgeConfig c = new KnowledgeConfig();
    c.addr = get(env, "ADDR", ":8081");
    c.databaseUrl = get(env, "DATABASE_URL", "");
    c.databaseSchema = get(env, "DATABASE_SCHEMA", "");
    c.cohereKey = get(env, "COHERE_API_KEY", "");
    c.jwtSecret = get(env, "JWT_SECRET", "");
    c.jwtIssuer = get(env, "JWT_ISSUER", "pullwise");
    c.jwtAudience = get(env, "JWT_AUDIENCE", "pullwise-knowledge");
    c.tlsCertFile = get(env, "TLS_CERT_FILE", "");
    c.tlsKeyFile = get(env, "TLS_KEY_FILE", "");
    c.tlsClientCaFile = get(env, "TLS_CLIENT_CA_FILE", "");

    List<String> problems = new ArrayList<>();
    if (c.databaseUrl.isEmpty()) {
      problems.add("DATABASE_URL is required");
    }
    if (c.cohereKey.isEmpty()) {
      problems.add("COHERE_API_KEY is required");
    }
    if (c.jwtSecret.getBytes().length < MIN_SECRET_BYTES) {
      problems.add("JWT_SECRET is required and must be at least 32 bytes");
    }
    if (c.tlsCertFile.isEmpty() != c.tlsKeyFile.isEmpty()) {
      problems.add("TLS_CERT_FILE and TLS_KEY_FILE must be set together");
    }
    if (!c.tlsClientCaFile.isEmpty() && c.tlsCertFile.isEmpty()) {
      problems.add("TLS_CLIENT_CA_FILE needs TLS_CERT_FILE and TLS_KEY_FILE");
    }
    if (!c.addr.contains(":")) {
      problems.add("ADDR must look like :8081 or host:8081");
    }

    if (!problems.isEmpty()) {
      throw new IllegalStateException("invalid configuration:\n" + String.join("\n", problems));
    }
    return c;
  }

  // Turns ADDR and TLS_* into the Spring Boot server settings.
  public static Map<String, Object> serverProperties(Map<String, String> env) {
    Map<String, Object> props = new HashMap<>();

    String addr = get(env, "ADDR", ":8081");
    int colon = addr.lastIndexOf(':');
    if (colon >= 0) {
      String host = addr.substring(0, colon);
      String port = addr.substring(colon + 1);
      if (!host.isEmpty()) {
        props.put("server.address", host);
      }
      props.put("server.port", port);
    }

    String cert = get(env, "TLS_CERT_FILE", "");
    String key = get(env, "TLS_KEY_FILE", "");
    String clientCa = get(env, "TLS_CLIENT_CA_FILE", "");
    if (!cert.isEmpty() && !key.isEmpty()) {
      props.put("server.ssl.enabled", "true");
      props.put("server.ssl.certificate", "file:" + cert);
      props.put("server.ssl.certificate-private-key", "file:" + key);
      props.put("server.ssl.enabled-protocols", "TLSv1.3");
    }
    if (!cert.isEmpty() && !clientCa.isEmpty()) {
      // Mutual TLS: callers must show a certificate signed by this CA.
      props.put("server.ssl.trust-certificate", "file:" + clientCa);
      props.put("server.ssl.client-auth", "need");
    }
    return props;
  }

  private static String get(Map<String, String> env, String name, String fallback) {
    String value = env.get(name);
    if (value == null || value.isEmpty()) {
      return fallback;
    }
    return value;
  }
}
