package io.github.chxragsaxena.pullwise.backend.store;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Opens the PostgreSQL connection pool and applies the SQL migrations.
public class Database {

  // Applied in this order. Keep in sync with src/main/resources/migrations.
  static final List<String> MIGRATIONS = List.of(
      "0001_init", "0002_auth", "0003_review_owner", "0004_custom_rules", "0005_user_repos");

  // Any fixed number: it stops two servers from migrating at the same time.
  static final long MIGRATION_LOCK_ID = 727_001;

  public static HikariDataSource open(String databaseUrl) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(toJdbcUrl(databaseUrl));
    config.setMaximumPoolSize(10);
    config.setMinimumIdle(5);
    config.setMaxLifetime(30 * 60 * 1000);
    return new HikariDataSource(config);
  }

  // Turns postgres://user:pass@host:5432/db?sslmode=require into a JDBC URL.
  public static String toJdbcUrl(String databaseUrl) {
    if (databaseUrl.startsWith("jdbc:")) {
      return databaseUrl;
    }
    URI uri = URI.create(databaseUrl);
    StringBuilder url = new StringBuilder("jdbc:postgresql://").append(uri.getHost());
    if (uri.getPort() != -1) {
      url.append(':').append(uri.getPort());
    }
    url.append(uri.getRawPath());

    StringBuilder params = new StringBuilder();
    if (uri.getRawUserInfo() != null) {
      String[] userAndPassword = uri.getRawUserInfo().split(":", 2);
      addParam(params, "user", decode(userAndPassword[0]));
      if (userAndPassword.length == 2) {
        addParam(params, "password", decode(userAndPassword[1]));
      }
    }
    if (uri.getRawQuery() != null) {
      for (String pair : uri.getRawQuery().split("&")) {
        String[] kv = pair.split("=", 2);
        String name = kv[0].equals("channel_binding") ? "channelBinding" : kv[0];
        addParam(params, name, kv.length == 2 ? decode(kv[1]) : "");
      }
    }
    if (params.length() > 0) {
      url.append('?').append(params);
    }
    return url.toString();
  }

  private static void addParam(StringBuilder params, String name, String value) {
    if (params.length() > 0) {
      params.append('&');
    }
    params.append(name).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
  }

  private static String decode(String s) {
    return URLDecoder.decode(s, StandardCharsets.UTF_8);
  }

  // Applies every migration not yet in schema_migrations, one transaction each.
  public static void migrate(HikariDataSource pool) throws Exception {
    // The advisory lock belongs to one session, so the same connection is used throughout.
    try (Connection conn = pool.getConnection(); Statement st = conn.createStatement()) {
      st.execute("SELECT pg_advisory_lock(" + MIGRATION_LOCK_ID + ")");
      try {
        st.execute("CREATE TABLE IF NOT EXISTS schema_migrations ("
            + " version TEXT PRIMARY KEY, applied_at TIMESTAMPTZ NOT NULL DEFAULT now())");

        Set<String> applied = new HashSet<>();
        try (ResultSet rs = st.executeQuery("SELECT version FROM schema_migrations")) {
          while (rs.next()) {
            applied.add(rs.getString(1));
          }
        }

        for (String version : MIGRATIONS) {
          if (applied.contains(version)) {
            continue;
          }
          conn.setAutoCommit(false);
          try {
            st.execute(readMigration(version));
            st.execute("INSERT INTO schema_migrations (version) VALUES ('" + version + "')");
            conn.commit();
          } catch (Exception e) {
            conn.rollback();
            throw new Exception("apply migration " + version + ": " + e.getMessage(), e);
          } finally {
            conn.setAutoCommit(true);
          }
        }
      } finally {
        st.execute("SELECT pg_advisory_unlock(" + MIGRATION_LOCK_ID + ")");
      }
    }
  }

  static String readMigration(String version) throws Exception {
    try (InputStream in = Database.class.getResourceAsStream("/migrations/" + version + ".sql")) {
      if (in == null) {
        throw new IllegalStateException("missing migration file " + version + ".sql");
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
