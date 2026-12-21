package io.github.chxragsaxena.pullwise.knowledge.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KnowledgeConfigTest {

  static Map<String, String> required() {
    Map<String, String> env = new HashMap<>();
    env.put("DATABASE_URL", "postgres://u:p@localhost/db");
    env.put("COHERE_API_KEY", "key");
    env.put("JWT_SECRET", "0123456789abcdef0123456789abcdef");
    return env;
  }

  @Test
  void defaults() {
    KnowledgeConfig c = KnowledgeConfig.load(required());
    assertEquals(":8081", c.addr);
    assertEquals("pullwise", c.jwtIssuer);
    assertEquals("pullwise-knowledge", c.jwtAudience);
  }

  @Test
  void everyProblemIsReportedAtOnce() {
    Exception e = assertThrows(IllegalStateException.class, () -> KnowledgeConfig.load(new HashMap<>()));
    assertTrue(e.getMessage().contains("DATABASE_URL"));
    assertTrue(e.getMessage().contains("COHERE_API_KEY"));
    assertTrue(e.getMessage().contains("JWT_SECRET"));
  }

  @Test
  void tlsSettingsMustBeConsistent() {
    String[][] cases = {
        // cert, key, client CA, should fail
        {"", "", "", "ok"},
        {"c", "k", "", "ok"},
        {"c", "k", "ca", "ok"},
        {"c", "", "", "fail"},
        {"", "k", "", "fail"},
        {"", "", "ca", "fail"},
    };
    for (String[] tc : cases) {
      Map<String, String> env = required();
      env.put("TLS_CERT_FILE", tc[0]);
      env.put("TLS_KEY_FILE", tc[1]);
      env.put("TLS_CLIENT_CA_FILE", tc[2]);
      if (tc[3].equals("fail")) {
        assertThrows(IllegalStateException.class, () -> KnowledgeConfig.load(env));
      } else {
        assertDoesNotThrow(() -> KnowledgeConfig.load(env));
      }
    }
  }

  @Test
  void addrAndTlsBecomeServerProperties() {
    Map<String, String> env = new HashMap<>();
    env.put("ADDR", "127.0.0.1:9000");
    env.put("TLS_CERT_FILE", "certs/server.pem");
    env.put("TLS_KEY_FILE", "certs/server-key.pem");
    env.put("TLS_CLIENT_CA_FILE", "certs/ca.pem");
    Map<String, Object> props = KnowledgeConfig.serverProperties(env);
    assertEquals("127.0.0.1", props.get("server.address"));
    assertEquals("9000", props.get("server.port"));
    assertEquals("need", props.get("server.ssl.client-auth"));
    assertEquals("TLSv1.3", props.get("server.ssl.enabled-protocols"));
  }
}
