package io.github.chxragsaxena.pullwise.backend.store;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.zaxxer.hikari.HikariDataSource;
import io.github.chxragsaxena.pullwise.backend.auth.GitHubProfile;
import io.github.chxragsaxena.pullwise.backend.auth.StoredTokens;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import io.github.chxragsaxena.pullwise.backend.review.PullRequest;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.ReviewFinishedException;
import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.rules.RuleLimitException;
import io.github.chxragsaxena.pullwise.backend.rules.RuleSkills;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import java.net.URI;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// Needs TEST_DATABASE_URL pointing at a PostgreSQL database whose name ends in _test (it gets wiped).
class StoreTest {

  HikariDataSource pool;
  ReviewStore reviews;
  RuleStore rules;
  UserStore users;
  RepoHistoryStore repos;

  @BeforeEach
  void setUp() throws Exception {
    String url = System.getenv("TEST_DATABASE_URL");
    assumeTrue(url != null && !url.isEmpty(), "TEST_DATABASE_URL not set; skipping PostgreSQL tests");
    assertTrue(URI.create(url).getPath().endsWith("_test"), "TEST_DATABASE_URL must name a *_test database");

    pool = Database.open(url);
    try (Connection conn = pool.getConnection(); Statement st = conn.createStatement()) {
      st.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
    }
    Database.migrate(pool);
    Database.migrate(pool); // running twice is a no-op
    reviews = new ReviewStore(pool);
    rules = new RuleStore(pool);
    users = new UserStore(pool);
    repos = new RepoHistoryStore(pool);

    Skill go = new Skill("go", "Go", 1, List.of("go"), "",
        List.of(new Check("naming", "Names", Check.KIND_AI, "", 0, "medium", "")), Map.of());
    reviews.syncSkills(List.of(go, RuleSkills.placeholder()));
  }

  @AfterEach
  void tearDown() {
    if (pool != null) {
      pool.close();
    }
  }

  static Finding finding(String severity) {
    Finding f = new Finding();
    f.skillId = "go";
    f.checkId = "naming";
    f.source = Finding.SOURCE_AI;
    f.severity = severity;
    f.confidence = 0.5;
    f.file = "main.go";
    f.line = 4;
    f.evidence = "e";
    f.found = "f";
    f.why = "w";
    f.improvement = "i";
    return f;
  }

  User user(long githubId) {
    return users.upsertGitHubUser(new GitHubProfile(githubId, "dev" + githubId, "Dev", "", "https://a/x.png"));
  }

  @Test
  void reviewLifecycle() {
    Review rv = reviews.createReview("Acme", "App", 7, null);
    assertEquals(Status.QUEUED, rv.status);

    reviews.setStatus(rv.id, Status.FETCHING_PR, "Fetching");
    PullRequest pr = new PullRequest();
    pr.title = "Add it";
    pr.headSha = "abc";
    pr.filesChanged = 2;
    reviews.savePullRequest(rv.id, pr);
    reviews.completeReview(rv.id, List.of(finding("high"), finding("medium")), "Review complete");

    Review got = reviews.getReview(rv.id, null);
    assertEquals(Status.COMPLETED, got.status);
    assertEquals("Add it", got.pullRequest.title);
    assertEquals("abc", got.pullRequest.headSha);
    assertEquals(2, got.findings.size());
    assertEquals(1, got.counts.high);
    assertEquals(1, reviews.listReviews(null, 10).get(0).counts.medium);

    Finding f = reviews.getFinding(rv.id, got.findings.get(0).id, null);
    assertEquals("main.go", f.file);
    assertThrows(ReviewFinishedException.class, () -> reviews.failReview(rv.id, "timeout", "late"));
  }

  @Test
  void privateReviewsAreHiddenFromOthers() {
    User owner = user(1);
    Review rv = reviews.createReview("acme", "app", 1, Long.valueOf(owner.id()));
    assertEquals(rv.id, reviews.getReview(rv.id, Long.valueOf(owner.id())).id);
    assertThrows(NotFoundException.class, () -> reviews.getReview(rv.id, null));
    assertTrue(reviews.listReviews(null, 10).isEmpty());
    assertThrows(NotFoundException.class, () -> reviews.getReview("not-a-number", null));
  }

  @Test
  void restartFailsUnfinishedReviews() {
    Review rv = reviews.createReview("acme", "app", 1, null);
    assertEquals(1, reviews.failInterrupted());
    Review got = reviews.getReview(rv.id, null);
    assertEquals(Status.FAILED, got.status);
    assertEquals("interrupted", got.error.code());
  }

  @Test
  void rulesAreCopiedIntoNewReviews() {
    String uid = user(2).id();
    Rule created = rules.createRule(uid, new Rule("", "No prints", "Never print.", "high", true), 20);
    rules.createRule(uid, new Rule("", "Off", "Disabled rule.", "medium", false), 20);
    assertEquals(2, rules.listRules(uid).size());

    Review rv = reviews.createReview("acme", "app", 1, Long.valueOf(uid));
    List<Rule> copied = rules.reviewRules(rv.id);
    assertEquals(1, copied.size());
    assertEquals(created.id(), copied.get(0).id());

    rules.updateRule(uid, created.id(), new Rule("", "Renamed", "Never print.", "high", true));
    assertEquals("No prints", rules.reviewRules(rv.id).get(0).title()); // the review keeps its copy
    rules.deleteRule(uid, created.id());
    assertThrows(NotFoundException.class, () -> rules.deleteRule(uid, created.id()));
    assertThrows(RuleLimitException.class, () -> rules.createRule(uid, new Rule("", "t", "i", "high", true), 1));
  }

  @Test
  void sessionsAndTokens() {
    User u = user(3);
    byte[] hash = new byte[32];
    hash[0] = 7;
    users.createSession(hash, u.id(), Instant.now().plus(1, ChronoUnit.DAYS));
    assertEquals(u.id(), users.getSessionUser(hash).id());
    users.deleteSession(hash);
    assertNull(users.getSessionUser(hash));

    StoredTokens none = users.getTokens(u.id());
    assertTrue(none == null || none.accessEnc() == null); // a user who never stored a token has none
    users.saveTokens(u.id(), new byte[] {1, 2}, null, null);
    assertArrayEquals(new byte[] {1, 2}, users.getTokens(u.id()).accessEnc());
    assertEquals(u.id(), user(3).id()); // signing in again keeps the same user
  }

  @Test
  void recentReposNewestFirst() {
    String uid = user(4).id();
    repos.rememberRepo(uid, "acme/one");
    repos.rememberRepo(uid, "acme/two");
    repos.rememberRepo(uid, "acme/one");
    assertEquals(List.of("acme/one", "acme/two"), repos.recentRepos(uid, 20));
  }
}
