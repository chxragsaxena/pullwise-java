package io.github.chxragsaxena.pullwise.backend.store;

import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// Remembers which repositories a signed-in user has used, to suggest them next time.
public class RepoHistoryStore {

  // How many repositories are kept per user; the least recently used are dropped.
  static final int MAX_REMEMBERED = 50;

  private final JdbcTemplate db;
  private final TransactionTemplate tx;

  public RepoHistoryStore(DataSource dataSource) {
    this.db = new JdbcTemplate(dataSource);
    this.tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  // Records a use of repo (lowercase owner/name), moving it to the front.
  public void rememberRepo(String userId, String repo) {
    Long uid = Ids.parse(userId);
    if (uid == null) {
      throw new IllegalArgumentException("remember repo: invalid user id");
    }
    if (!repo.matches("[a-z0-9_.-]{1,100}/[a-z0-9_.-]{1,100}")) {
      throw new IllegalArgumentException("remember repo: " + repo + " is not a lowercase owner/name");
    }
    tx.executeWithoutResult(status -> {
      db.update("""
          INSERT INTO user_repos (user_id, repo) VALUES (?, ?)
          ON CONFLICT (user_id, repo) DO UPDATE SET uses = user_repos.uses + 1, last_used_at = now()""", uid, repo);
      db.update("""
          DELETE FROM user_repos WHERE user_id = ? AND repo NOT IN (
            SELECT repo FROM user_repos WHERE user_id = ? ORDER BY last_used_at DESC, repo LIMIT ?)""",
          uid, uid, MAX_REMEMBERED);
    });
  }

  // The user's repositories, most recently used first.
  public List<String> recentRepos(String userId, int limit) {
    Long uid = Ids.parse(userId);
    if (uid == null) {
      return List.of();
    }
    return db.queryForList("SELECT repo FROM user_repos WHERE user_id = ? ORDER BY last_used_at DESC, repo LIMIT ?",
        String.class, uid, limit);
  }
}
