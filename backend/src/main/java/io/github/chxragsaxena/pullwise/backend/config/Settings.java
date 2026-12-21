package io.github.chxragsaxena.pullwise.backend.config;

import io.github.chxragsaxena.pullwise.backend.ai.ClaudeProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// All server settings, read from environment variables (and .env files) with the Go server's names.
public class Settings {

  public String addr;
  public String databaseUrl;
  public String githubToken;
  public String groqApiKey;
  // When set, reviews use Claude instead of Groq.
  public String anthropicApiKey;
  public String claudeModel;

  public String githubOAuthClientId;
  public String githubOAuthClientSecret;
  public String githubOAuthRedirectUrl;
  public String sessionSecret;
  // Where the browser is sent after a successful login.
  public String frontendUrl;
  public boolean secureCookies;

  public String knowledgeUrl;
  public String knowledgeJwtSecret;
  public String knowledgeJwtIssuer;
  public String knowledgeJwtAudience;
  public String knowledgeTlsCaFile;
  public String knowledgeTlsCertFile;
  public String knowledgeTlsKeyFile;

  public int maxConcurrentReviews;
  public int maxQueuedReviews;
  public Duration reviewTimeout;
  public int createRatePerMinute;
  public int createBurst;
  // A rate of 0 turns the limit off.
  public int askRatePerMinute;
  public int askBurst;

  // Reads every setting and reports all problems together.
  public static Settings load(Map<String, String> env) {
    List<String> problems = new ArrayList<>();
    Settings s = new Settings();
    s.addr = get(env, "ADDR", ":8080");
    s.databaseUrl = get(env, "DATABASE_URL", "");
    s.githubToken = get(env, "GITHUB_TOKEN", "");
    s.groqApiKey = get(env, "GROQ_API_KEY", "");
    s.anthropicApiKey = get(env, "ANTHROPIC_API_KEY", "");
    s.claudeModel = get(env, "CLAUDE_MODEL", ClaudeProvider.DEFAULT_MODEL);

    s.githubOAuthClientId = get(env, "GITHUB_OAUTH_CLIENT_ID", "");
    s.githubOAuthClientSecret = get(env, "GITHUB_OAUTH_CLIENT_SECRET", "");
    s.githubOAuthRedirectUrl = get(env, "GITHUB_OAUTH_REDIRECT_URL", "http://localhost:8080/auth/github/callback");
    s.sessionSecret = get(env, "SESSION_SECRET", "");
    s.frontendUrl = get(env, "FRONTEND_URL", "http://localhost:5173");
    s.secureCookies = get(env, "SECURE_COOKIES", "").equals("true");

    s.knowledgeUrl = get(env, "KNOWLEDGE_URL", "");
    s.knowledgeJwtSecret = get(env, "KNOWLEDGE_JWT_SECRET", "");
    s.knowledgeJwtIssuer = get(env, "KNOWLEDGE_JWT_ISSUER", "pullwise");
    s.knowledgeJwtAudience = get(env, "KNOWLEDGE_JWT_AUDIENCE", "pullwise-knowledge");
    s.knowledgeTlsCaFile = get(env, "KNOWLEDGE_TLS_CA_FILE", "");
    s.knowledgeTlsCertFile = get(env, "KNOWLEDGE_TLS_CERT_FILE", "");
    s.knowledgeTlsKeyFile = get(env, "KNOWLEDGE_TLS_KEY_FILE", "");

    if (!s.knowledgeUrl.isEmpty() && s.knowledgeJwtSecret.getBytes().length < 32) {
      problems.add("KNOWLEDGE_JWT_SECRET (at least 32 bytes) is required when KNOWLEDGE_URL is set");
    }
    if (s.knowledgeTlsCertFile.isEmpty() != s.knowledgeTlsKeyFile.isEmpty()) {
      problems.add("KNOWLEDGE_TLS_CERT_FILE and KNOWLEDGE_TLS_KEY_FILE must be set together");
    }
    if (s.databaseUrl.isEmpty()) {
      problems.add("DATABASE_URL is required (see .env.example)");
    }
    if (!s.githubOAuthClientId.isEmpty() && s.sessionSecret.isEmpty()) {
      problems.add("SESSION_SECRET is required when GITHUB_OAUTH_CLIENT_ID is set");
    }

    s.maxConcurrentReviews = number(env, "MAX_CONCURRENT_REVIEWS", 2, 1, problems);
    s.maxQueuedReviews = number(env, "MAX_QUEUED_REVIEWS", 50, 1, problems);
    s.createRatePerMinute = number(env, "CREATE_RATE_PER_MINUTE", 20, 0, problems);
    s.createBurst = number(env, "CREATE_BURST", 10, 1, problems);
    s.askRatePerMinute = number(env, "ASK_RATE_PER_MINUTE", 10, 0, problems);
    s.askBurst = number(env, "ASK_BURST", 5, 1, problems);
    s.reviewTimeout = duration(env, "REVIEW_TIMEOUT", Duration.ofMinutes(5), problems);

    if (!problems.isEmpty()) {
      throw new IllegalStateException("invalid configuration:\n" + String.join("\n", problems));
    }
    return s;
  }

  // The real environment, plus KEY=VALUE lines from .env or ../.env for anything not already set.
  public static Map<String, String> environmentWithDotEnv() throws Exception {
    Map<String, String> env = new HashMap<>();
    for (String file : List.of("../.env", ".env")) {
      Path path = Path.of(file);
      if (Files.exists(path)) {
        env.putAll(parseDotEnv(path));
      }
    }
    env.putAll(System.getenv());
    return env;
  }

  static Map<String, String> parseDotEnv(Path path) throws Exception {
    Map<String, String> pairs = new HashMap<>();
    int lineNumber = 0;
    for (String raw : Files.readAllLines(path)) {
      lineNumber++;
      String line = raw.strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      if (line.startsWith("export ")) {
        line = line.substring(7).strip();
      }
      int eq = line.indexOf('=');
      if (eq <= 0) {
        throw new IllegalStateException(path + ":" + lineNumber + ": expected KEY=VALUE");
      }
      String key = line.substring(0, eq).strip();
      String value = line.substring(eq + 1).strip();
      // Strip one matching pair of surrounding quotes.
      if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
          && value.charAt(value.length() - 1) == value.charAt(0)) {
        value = value.substring(1, value.length() - 1);
      }
      pairs.put(key, value);
    }
    return pairs;
  }

  private static String get(Map<String, String> env, String key, String fallback) {
    String v = env.get(key);
    return v == null || v.isEmpty() ? fallback : v;
  }

  private static int number(Map<String, String> env, String key, int fallback, int min, List<String> problems) {
    String raw = get(env, key, "");
    if (raw.isEmpty()) {
      return fallback;
    }
    try {
      int n = Integer.parseInt(raw);
      if (n >= min) {
        return n;
      }
    } catch (NumberFormatException e) {
      // reported below
    }
    problems.add(key + " must be a whole number of at least " + min + ", got \"" + raw + "\"");
    return fallback;
  }

  // Accepts Go-style durations: "90s", "5m", "1h", "1m30s".
  private static Duration duration(Map<String, String> env, String key, Duration fallback, List<String> problems) {
    String raw = get(env, key, "");
    if (raw.isEmpty()) {
      return fallback;
    }
    try {
      Duration d = Duration.parse("PT" + raw.toUpperCase());
      if (!d.isNegative() && !d.isZero()) {
        return d;
      }
    } catch (Exception e) {
      // reported below
    }
    problems.add(key + " must be a positive duration like 5m or 90s, got \"" + raw + "\"");
    return fallback;
  }
}
