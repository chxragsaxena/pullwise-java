package io.github.chxragsaxena.pullwise.knowledge.store;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Opens the PostgreSQL connection pool and applies the SQL migrations.
public class Database {

  // The migration files, applied in this order. Keep in sync with src/main/resources/migrations.
  static final List<String> MIGRATIONS = List.of("0001_init", "0002_keyword_search");

  // Any fixed number: it stops two instances from migrating at the same time.
  static final long MIGRATION_LOCK_ID = 727_002;

  // Opens a pool. A schema keeps this service's tables apart when the database is shared.
  public static HikariDataSource open(String databaseUrl, String schema) throws Exception {
    String jdbcUrl = toJdbcUrl(databaseUrl);

    if (!schema.isEmpty()) {
      if (!schema.matches("[a-z_][a-z0-9_]{0,62}")) {
        throw new IllegalArgumentException("DATABASE_SCHEMA \"" + schema + "\" must be lowercase letters, digits and underscores");
      }
      try (Connection conn = DriverManager.getConnection(jdbcUrl);
          Statement st = conn.createStatement()) {
        st.execute("CREATE SCHEMA IF NOT EXISTS \"" + schema + "\"");
      }
      // public stays on the path so the vector type is found if pgvector was installed there.
      jdbcUrl += (jdbcUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema + ",public";
    }

    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(jdbcUrl);
    config.setMaximumPoolSize(10);
    config.setMinimumIdle(5);
    config.setMaxLifetime(30 * 60 * 1000);
    HikariDataSource pool = new HikariDataSource(config);

    if (!schema.isEmpty()) {
      checkSchema(pool, schema);
    }
    return pool;
  }

  // A pooled connection (host with "-pooler") ignores the schema; refuse it instead of using public.
  static void checkSchema(HikariDataSource pool, String want) throws Exception {
    try (Connection conn = pool.getConnection();
        Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery("SELECT current_schema()")) {
      rs.next();
      String got = rs.getString(1);
      if (!want.equals(got)) {
        pool.close();
        throw new IllegalStateException("the database connection uses schema \"" + got + "\", not \"" + want
            + "\": DATABASE_URL is probably a pooled connection; use the direct connection string");
      }
    }
  }

  // Turns postgres://user:pass@host:5432/db?sslmode=require into a JDBC URL.
  public static String toJdbcUrl(String databaseUrl) {
    if (databaseUrl.startsWith("jdbc:")) {
      return databaseUrl;
    }
    URI uri = URI.create(databaseUrl);
    if (!"postgres".equals(uri.getScheme()) && !"postgresql".equals(uri.getScheme())) {
      throw new IllegalArgumentException("DATABASE_URL must start with postgres:// or jdbc:postgresql://");
    }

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
    params.append(name).append('=').append(java.net.URLEncoder.encode(value, StandardCharsets.UTF_8));
  }

  private static String decode(String s) {
    return URLDecoder.decode(s, StandardCharsets.UTF_8);
  }

  // Applies every migration not yet in schema_migrations, one transaction each.
  public static void migrate(HikariDataSource pool) throws Exception {
    // The advisory lock belongs to one session, so the same connection is used throughout.
    try (Connection conn = pool.getConnection()) {
      try (PreparedStatement st = conn.prepareStatement("SELECT pg_advisory_lock(?)")) {
        st.setLong(1, MIGRATION_LOCK_ID);
        st.execute();
      }
      try {
        try (Statement st = conn.createStatement()) {
          st.execute("CREATE TABLE IF NOT EXISTS schema_migrations ("
              + " version TEXT PRIMARY KEY,"
              + " applied_at TIMESTAMPTZ NOT NULL DEFAULT now())");
        }

        Set<String> applied = new HashSet<>();
        try (Statement st = conn.createStatement();
            ResultSet rs = st.executeQuery("SELECT version FROM schema_migrations")) {
          while (rs.next()) {
            applied.add(rs.getString(1));
          }
        }

        for (String version : MIGRATIONS) {
          if (!applied.contains(version)) {
            applyOne(conn, version, readMigration(version));
          }
        }
      } finally {
        try (PreparedStatement st = conn.prepareStatement("SELECT pg_advisory_unlock(?)")) {
          st.setLong(1, MIGRATION_LOCK_ID);
          st.execute();
        }
      }
    }
  }

  static void applyOne(Connection conn, String version, String sql) throws Exception {
    conn.setAutoCommit(false);
    try {
      try (Statement st = conn.createStatement()) {
        st.execute(sql);
      }
      try (PreparedStatement st = conn.prepareStatement("INSERT INTO schema_migrations (version) VALUES (?)")) {
        st.setString(1, version);
        st.executeUpdate();
      }
      conn.commit();
    } catch (Exception e) {
      conn.rollback();
      throw new Exception("apply migration " + version + ": " + e.getMessage(), e);
    } finally {
      conn.setAutoCommit(true);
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
