package io.github.chxragsaxena.pullwise.backend.store;

import io.github.chxragsaxena.pullwise.backend.auth.GitHubProfile;
import io.github.chxragsaxena.pullwise.backend.auth.StoredTokens;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

// Stores users, their encrypted GitHub tokens and their sessions.
public class UserStore {

  private final JdbcTemplate db;

  public UserStore(DataSource dataSource) {
    this.db = new JdbcTemplate(dataSource);
  }

  // Creates or updates the user for a GitHub account.
  public User upsertGitHubUser(GitHubProfile p) {
    Long id = db.queryForObject("""
        INSERT INTO users (github_id, name, email, github_login, avatar_url)
        VALUES (?, ?, ?, ?, ?)
        ON CONFLICT (github_id) DO UPDATE
        SET name = EXCLUDED.name, email = EXCLUDED.email,
            github_login = EXCLUDED.github_login, avatar_url = EXCLUDED.avatar_url
        RETURNING id""", Long.class,
        p.id(), p.name(), p.email().isEmpty() ? null : p.email(), p.login(), p.avatarUrl());
    return new User(String.valueOf(id), p.login(), p.name(), p.avatarUrl());
  }

  // refreshEnc and expiresAt may be null.
  public void saveTokens(String userId, byte[] accessEnc, byte[] refreshEnc, Instant expiresAt) {
    db.update("UPDATE users SET access_token_enc = ?, refresh_token_enc = ?, token_expires_at = ? WHERE id = ?",
        accessEnc, refreshEnc, expiresAt == null ? null : Timestamp.from(expiresAt), Ids.parse(userId));
  }

  // The user's encrypted tokens, or null if there is no such user.
  public StoredTokens getTokens(String userId) {
    List<StoredTokens> found = db.query(
        "SELECT access_token_enc, refresh_token_enc, token_expires_at FROM users WHERE id = ?",
        (rs, i) -> {
          Timestamp expires = rs.getTimestamp("token_expires_at");
          return new StoredTokens(rs.getBytes("access_token_enc"), rs.getBytes("refresh_token_enc"),
              expires == null ? null : expires.toInstant());
        }, Ids.parse(userId));
    return found.isEmpty() ? null : found.get(0);
  }

  // Sessions are stored by the SHA-256 hash of their token, never the token itself.
  public void createSession(byte[] tokenHash, String userId, Instant expiresAt) {
    db.update("INSERT INTO sessions (token_hash, user_id, expires_at) VALUES (?, ?, ?)",
        tokenHash, Ids.parse(userId), Timestamp.from(expiresAt));
  }

  // The user of an unexpired session, or null.
  public User getSessionUser(byte[] tokenHash) {
    List<User> found = db.query("""
        SELECT u.id, u.github_login, u.name, u.avatar_url
        FROM sessions s JOIN users u ON u.id = s.user_id
        WHERE s.token_hash = ? AND s.expires_at > now()""",
        (rs, i) -> new User(String.valueOf(rs.getLong("id")), rs.getString("github_login"),
            rs.getString("name"), rs.getString("avatar_url")),
        (Object) tokenHash);
    return found.isEmpty() ? null : found.get(0);
  }

  public void deleteSession(byte[] tokenHash) {
    db.update("DELETE FROM sessions WHERE token_hash = ?", (Object) tokenHash);
  }

  public int deleteExpiredSessions() {
    return db.update("DELETE FROM sessions WHERE expires_at <= now()");
  }
}
