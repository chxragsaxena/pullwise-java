package io.github.chxragsaxena.pullwise.backend.store;

import io.github.chxragsaxena.pullwise.backend.review.Counts;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import io.github.chxragsaxena.pullwise.backend.review.PullRequest;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.ReviewFinishedException;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// Stores reviews, their pull requests and findings in PostgreSQL.
public class ReviewStore {

  // A review joined with its pull request and repository; the head commit comes from the review.
  static final String REVIEW_SELECT = """
      SELECT r.id, r.status, r.status_message, r.status_at, r.error_code, r.error_message,
             r.created_at, r.completed_at, r.head_sha,
             repo.owner, repo.name, pr.number, pr.title, pr.author, pr.url, pr.state,
             pr.files_changed, pr.additions, pr.deletions
      FROM reviews r
      JOIN pull_requests pr ON pr.id = r.pull_request_id
      JOIN repositories repo ON repo.id = pr.repository_id""";

  static final String FINDING_COLUMNS = """
      id, skill_id, check_id, source, severity, confidence, file,
      line, end_line, evidence, found, why, improvement, lesson_id""";

  // Anonymous reviews are visible to everyone; owned reviews only to their owner.
  static final String VISIBLE_TO_VIEWER = "(r.owner_id IS NULL OR r.owner_id = ?::bigint)";

  private final JdbcTemplate db;
  private final TransactionTemplate tx;

  public ReviewStore(DataSource dataSource) {
    this.db = new JdbcTemplate(dataSource);
    this.tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
  }

  // Makes the skills table match the loaded skills, so findings can point at them.
  public void syncSkills(List<Skill> skills) {
    for (Skill s : skills) {
      db.update(con -> {
        var ps = con.prepareStatement("""
            INSERT INTO skills (id, name, version, languages) VALUES (?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE
            SET name = EXCLUDED.name, version = EXCLUDED.version, languages = EXCLUDED.languages""");
        Array languages = con.createArrayOf("text", s.languages().toArray());
        ps.setString(1, s.id());
        ps.setString(2, s.name());
        ps.setInt(3, s.version());
        ps.setArray(4, languages);
        return ps;
      });
    }
  }

  // Records a new queued review, creating the repository and pull request rows the first time.
  public Review createReview(String owner, String repo, int number, Long viewerId) {
    Long reviewId = tx.execute(status -> {
      // The no-op update makes RETURNING give back the existing row on conflict.
      Long repoId = db.queryForObject("""
          INSERT INTO repositories (owner, name) VALUES (?, ?)
          ON CONFLICT (lower(owner), lower(name)) DO UPDATE SET owner = repositories.owner
          RETURNING id""", Long.class, owner, repo);
      Long prId = db.queryForObject("""
          INSERT INTO pull_requests (repository_id, number) VALUES (?, ?)
          ON CONFLICT (repository_id, number) DO UPDATE SET updated_at = now()
          RETURNING id""", Long.class, repoId, number);
      Long id = db.queryForObject("""
          INSERT INTO reviews (pull_request_id, owner_id, status_message) VALUES (?, ?::bigint, 'Waiting to start')
          RETURNING id""", Long.class, prId, viewerId);

      // A signed-in user's enabled rules are copied, so later edits never change this review.
      if (viewerId != null) {
        db.update("""
            INSERT INTO review_rules (review_id, rule_id, title, instructions, severity)
            SELECT ?, id, title, instructions, severity FROM custom_rules WHERE user_id = ? AND enabled""",
            id, viewerId);
      }
      return id;
    });
    return getReview(String.valueOf(reviewId), viewerId);
  }

  // A review with its findings, if the viewer may see it.
  public Review getReview(String id, Long viewerId) {
    Long n = Ids.parse(id);
    if (n == null) {
      throw new NotFoundException("review not found");
    }
    List<Review> found = db.query(REVIEW_SELECT + " WHERE r.id = ? AND " + VISIBLE_TO_VIEWER,
        (rs, i) -> readReview(rs), n, viewerId);
    if (found.isEmpty()) {
      throw new NotFoundException("review not found");
    }
    Review review = found.get(0);
    review.findings = db.query("SELECT " + FINDING_COLUMNS + " FROM findings WHERE review_id = ? ORDER BY id",
        (rs, i) -> readFinding(rs), n);
    review.counts = Counts.of(review.findings);
    return review;
  }

  // The most recent reviews, newest first, with severity counts but without findings.
  public List<Review> listReviews(Long viewerId, int limit) {
    String sql = """
        SELECT r.id, r.status, r.status_message, r.status_at, r.error_code, r.error_message,
               r.created_at, r.completed_at, r.head_sha,
               repo.owner, repo.name, pr.number, pr.title, pr.author, pr.url, pr.state,
               pr.files_changed, pr.additions, pr.deletions,
               c.critical, c.high, c.medium, c.suggestion
        FROM reviews r
        JOIN pull_requests pr ON pr.id = r.pull_request_id
        JOIN repositories repo ON repo.id = pr.repository_id
        CROSS JOIN LATERAL (
          SELECT COUNT(*) FILTER (WHERE f.severity = 'critical')   AS critical,
                 COUNT(*) FILTER (WHERE f.severity = 'high')       AS high,
                 COUNT(*) FILTER (WHERE f.severity = 'medium')     AS medium,
                 COUNT(*) FILTER (WHERE f.severity = 'suggestion') AS suggestion
          FROM findings f WHERE f.review_id = r.id
        ) c
        WHERE """ + VISIBLE_TO_VIEWER + """

        ORDER BY r.created_at DESC, r.id DESC
        LIMIT ?""";
    return db.query(sql, (rs, i) -> {
      Review review = readReview(rs);
      review.counts.critical = rs.getInt("critical");
      review.counts.high = rs.getInt("high");
      review.counts.medium = rs.getInt("medium");
      review.counts.suggestion = rs.getInt("suggestion");
      return review;
    }, viewerId, limit);
  }

  // One finding of a review, if the viewer may see the review.
  public Finding getFinding(String reviewId, String findingId, Long viewerId) {
    Long rid = Ids.parse(reviewId);
    Long fid = Ids.parse(findingId);
    if (rid == null || fid == null) {
      throw new NotFoundException("finding not found");
    }
    List<Finding> found = db.query("SELECT " + FINDING_COLUMNS + """
         FROM findings
        WHERE id = ? AND review_id = ?
          AND EXISTS (SELECT 1 FROM reviews r WHERE r.id = findings.review_id AND """ + VISIBLE_TO_VIEWER + ")",
        (rs, i) -> readFinding(rs), fid, rid, viewerId);
    if (found.isEmpty()) {
      throw new NotFoundException("finding not found");
    }
    return found.get(0);
  }

  // Moves an active review to a new status and records the progress line.
  public void setStatus(String id, Status status, String message) {
    long n = requireId(id);
    int changed = db.update("""
        UPDATE reviews SET status = ?, status_message = ?, status_at = now()
        WHERE id = ? AND status NOT IN ('completed', 'failed')""", status.value, message, n);
    requireChange(changed, n);
  }

  // Saves what GitHub told us about the pull request.
  public void savePullRequest(String id, PullRequest pr) {
    long n = requireId(id);
    tx.executeWithoutResult(status -> {
      List<Long> prIds = db.queryForList("UPDATE reviews SET head_sha = ? WHERE id = ? RETURNING pull_request_id",
          Long.class, pr.headSha, n);
      if (prIds.isEmpty()) {
        throw new NotFoundException("review not found");
      }
      db.update("""
          UPDATE pull_requests
          SET title = ?, author = ?, url = ?, state = ?, files_changed = ?, additions = ?, deletions = ?, updated_at = now()
          WHERE id = ?""", pr.title, pr.author, pr.url, pr.state, pr.filesChanged, pr.additions, pr.deletions, prIds.get(0));
    });
  }

  // Saves the findings and marks the review completed, in one transaction.
  public void completeReview(String id, List<Finding> findings, String message) {
    long n = requireId(id);
    tx.executeWithoutResult(status -> {
      int changed = db.update("""
          UPDATE reviews
          SET status = 'completed', status_message = ?, status_at = now(), completed_at = now()
          WHERE id = ? AND status NOT IN ('completed', 'failed')""", message, n);
      requireChange(changed, n);
      for (Finding f : findings) {
        db.update("""
            INSERT INTO findings (review_id, skill_id, check_id, source, severity, confidence,
                                  file, line, end_line, evidence, found, why, improvement, lesson_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            n, f.skillId, f.checkId, f.source, f.severity, f.confidence, f.file,
            f.line > 0 ? f.line : null, f.endLine > 0 ? f.endLine : null,
            f.evidence, f.found, f.why, f.improvement, f.lesson.isEmpty() ? null : f.lesson);
      }
    });
  }

  // Marks an active review failed.
  public void failReview(String id, String code, String message) {
    long n = requireId(id);
    int changed = db.update("""
        UPDATE reviews
        SET status = 'failed', status_message = ?, status_at = now(), completed_at = now(),
            error_code = ?, error_message = ?
        WHERE id = ? AND status NOT IN ('completed', 'failed')""", message, code, message, n);
    requireChange(changed, n);
  }

  // Marks every in-progress review failed; called at startup after a restart.
  public int failInterrupted() {
    String message = "The server restarted while this review was running. Please start it again.";
    return db.update("""
        UPDATE reviews
        SET status = 'failed', status_message = ?, status_at = now(), completed_at = now(),
            error_code = 'interrupted', error_message = ?
        WHERE status NOT IN ('completed', 'failed')""", message, message);
  }

  public boolean isReachable() {
    try {
      db.queryForObject("SELECT 1", Integer.class);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  private long requireId(String id) {
    Long n = Ids.parse(id);
    if (n == null) {
      throw new NotFoundException("review not found");
    }
    return n;
  }

  // No row updated means either "no such review" or "already finished".
  private void requireChange(int changed, long id) {
    if (changed > 0) {
      return;
    }
    Boolean exists = db.queryForObject("SELECT EXISTS (SELECT 1 FROM reviews WHERE id = ?)", Boolean.class, id);
    if (!Boolean.TRUE.equals(exists)) {
      throw new NotFoundException("review not found");
    }
    throw new ReviewFinishedException();
  }

  static Review readReview(ResultSet rs) throws SQLException {
    Review r = new Review();
    r.id = String.valueOf(rs.getLong("id"));
    r.status = Status.fromValue(rs.getString("status"));
    r.statusMessage = rs.getString("status_message");
    r.statusAt = rs.getTimestamp("status_at").toInstant();
    r.createdAt = rs.getTimestamp("created_at").toInstant();
    Timestamp completed = rs.getTimestamp("completed_at");
    r.completedAt = completed == null ? null : completed.toInstant();
    if (rs.getString("error_code") != null) {
      r.error = new Review.ErrorInfo(rs.getString("error_code"), rs.getString("error_message"));
    }
    PullRequest pr = r.pullRequest;
    pr.headSha = rs.getString("head_sha");
    pr.owner = rs.getString("owner");
    pr.repo = rs.getString("name");
    pr.number = rs.getInt("number");
    pr.title = rs.getString("title");
    pr.author = rs.getString("author");
    pr.url = rs.getString("url");
    pr.state = rs.getString("state");
    pr.filesChanged = rs.getInt("files_changed");
    pr.additions = rs.getInt("additions");
    pr.deletions = rs.getInt("deletions");
    return r;
  }

  static Finding readFinding(ResultSet rs) throws SQLException {
    Finding f = new Finding();
    f.id = String.valueOf(rs.getLong("id"));
    f.skillId = rs.getString("skill_id");
    f.checkId = rs.getString("check_id");
    f.source = rs.getString("source");
    f.severity = rs.getString("severity");
    f.confidence = rs.getFloat("confidence");
    f.file = rs.getString("file");
    f.line = rs.getInt("line");
    f.endLine = rs.getInt("end_line");
    f.evidence = rs.getString("evidence");
    f.found = rs.getString("found");
    f.why = rs.getString("why");
    f.improvement = rs.getString("improvement");
    f.lesson = rs.getString("lesson_id") == null ? "" : rs.getString("lesson_id");
    return f;
  }
}
