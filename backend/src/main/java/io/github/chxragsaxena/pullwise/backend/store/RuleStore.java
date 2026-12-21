package io.github.chxragsaxena.pullwise.backend.store;

import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.rules.RuleLimitException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

// Stores each user's own review rules, and the copy of them a review was started with.
public class RuleStore {

  static final String RULE_COLUMNS = "id, title, instructions, severity, enabled";

  private final JdbcTemplate db;

  public RuleStore(DataSource dataSource) {
    this.db = new JdbcTemplate(dataSource);
  }

  // The user's rules, oldest first.
  public List<Rule> listRules(String userId) {
    Long uid = Ids.parse(userId);
    if (uid == null) {
      return List.of();
    }
    return db.query("SELECT " + RULE_COLUMNS + " FROM custom_rules WHERE user_id = ? ORDER BY id",
        (rs, i) -> readRule(rs), uid);
  }

  // Inserts a rule unless the user already has max of them.
  public Rule createRule(String userId, Rule r, int max) {
    Long uid = Ids.parse(userId);
    if (uid == null) {
      throw new NotFoundException("rule not found");
    }
    List<Rule> created = db.query("""
        INSERT INTO custom_rules (user_id, title, instructions, severity, enabled)
        SELECT ?, ?, ?, ?, ? WHERE (SELECT count(*) FROM custom_rules WHERE user_id = ?) < ?
        RETURNING """ + " " + RULE_COLUMNS,
        (rs, i) -> readRule(rs), uid, r.title(), r.instructions(), r.severity(), r.enabled(), uid, max);
    if (created.isEmpty()) {
      throw new RuleLimitException();
    }
    return created.get(0);
  }

  // Replaces one of the user's rules.
  public Rule updateRule(String userId, String id, Rule r) {
    Long uid = Ids.parse(userId);
    Long rid = Ids.parse(id);
    if (uid == null || rid == null) {
      throw new NotFoundException("rule not found");
    }
    List<Rule> updated = db.query("""
        UPDATE custom_rules SET title = ?, instructions = ?, severity = ?, enabled = ?, updated_at = now()
        WHERE id = ? AND user_id = ? RETURNING """ + " " + RULE_COLUMNS,
        (rs, i) -> readRule(rs), r.title(), r.instructions(), r.severity(), r.enabled(), rid, uid);
    if (updated.isEmpty()) {
      throw new NotFoundException("rule not found");
    }
    return updated.get(0);
  }

  public void deleteRule(String userId, String id) {
    Long uid = Ids.parse(userId);
    Long rid = Ids.parse(id);
    if (uid == null || rid == null || db.update("DELETE FROM custom_rules WHERE id = ? AND user_id = ?", rid, uid) == 0) {
      throw new NotFoundException("rule not found");
    }
  }

  // The rules a review was started with.
  public List<Rule> reviewRules(String reviewId) {
    Long rid = Ids.parse(reviewId);
    if (rid == null) {
      return List.of();
    }
    return db.query("""
        SELECT rule_id AS id, title, instructions, severity, true AS enabled
        FROM review_rules WHERE review_id = ? ORDER BY rule_id""", (rs, i) -> readRule(rs), rid);
  }

  static Rule readRule(ResultSet rs) throws SQLException {
    return new Rule(String.valueOf(rs.getLong("id")), rs.getString("title"), rs.getString("instructions"),
        rs.getString("severity"), rs.getBoolean("enabled"));
  }
}
