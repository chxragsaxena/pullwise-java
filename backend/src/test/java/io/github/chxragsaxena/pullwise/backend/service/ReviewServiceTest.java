package io.github.chxragsaxena.pullwise.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.chxragsaxena.pullwise.backend.ai.AiFinding;
import io.github.chxragsaxena.pullwise.backend.ai.ReviewProvider;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PrFile;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PullRequestInfo;
import io.github.chxragsaxena.pullwise.backend.github.GitHubException;
import io.github.chxragsaxena.pullwise.backend.github.PullRequestRef;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewServiceTest {

  static final String URL = "https://github.com/acme/app/pull/7";
  static final String PATCH = "@@ -1,2 +1,3 @@\n package main\n+func big() {}\n func main() {}";

  ReviewStore store;
  RuleStore rules;
  GitHubClient github;
  ReviewService service;

  static Skill goSkill() {
    List<Check> checks = List.of(
        new Check("high-complexity", "Complex function", Check.KIND_DETERMINISTIC, "goast", 10, "high", ""),
        new Check("naming", "Clear names", Check.KIND_AI, "", 0, "medium", ""));
    return new Skill("go", "Go", 1, List.of("go"), "", checks, Map.of());
  }

  static Finding finding(String checkId, int line) {
    Finding f = new Finding();
    f.skillId = "go";
    f.checkId = checkId;
    f.file = "main.go";
    f.line = line;
    f.evidence = "func big() {}";
    f.found = "found";
    f.why = "why";
    f.improvement = "improve";
    return f;
  }

  @BeforeEach
  void setUp() throws Exception {
    store = mock(ReviewStore.class);
    rules = mock(RuleStore.class);
    github = mock(GitHubClient.class);
    Review queued = new Review();
    queued.id = "1";
    when(store.createReview(anyString(), anyString(), anyInt(), any())).thenReturn(queued);
    when(rules.reviewRules(anyString())).thenReturn(List.of());
    when(github.fetchPullRequest(any(), any())).thenReturn(
        new PullRequestInfo("Add big", "dev", URL, "open", "head1", "base1", 1, 1, 0));
    when(github.listFiles(any(), any())).thenReturn(List.of(
        new PrFile("main.go", "modified", 1, 0, PATCH), new PrFile("README.md", "modified", 1, 0, "+docs")));
    when(github.fileContent(any(), eq("main.go"), eq("head1"), any())).thenReturn("package main");
  }

  @AfterEach
  void tearDown() throws Exception {
    if (service != null) {
      service.close(Duration.ofSeconds(5));
    }
  }

  ReviewService build(List<StaticAnalyzer> analyzers, ReviewProvider ai, int maxConcurrent, int maxPending, Duration timeout) {
    service = new ReviewService(store, rules, github, List.of(goSkill()), analyzers, ai, null, maxConcurrent, maxPending, timeout);
    return service;
  }

  @SuppressWarnings("unchecked")
  @Test
  void reviewRunsAnalyzersAndAiThenCompletes() {
    StaticAnalyzer analyzer = files -> List.of(finding("high-complexity", 2), finding("high-complexity", 40));
    ReviewProvider ai = input -> List.of(new AiFinding("naming", "main.go", 2, 0, "func big", "f", "w", "i", 0.7));
    build(List.of(analyzer), ai, 2, 50, Duration.ofMinutes(1)).create(URL, "user-token", 5L);

    ArgumentCaptor<List<Finding>> saved = ArgumentCaptor.forClass(List.class);
    verify(store, timeout(5000)).completeReview(eq("1"), saved.capture(),
        eq("Review complete. Left out 1 finding in code this pull request did not change"));

    List<Finding> got = saved.getValue();
    assertEquals(2, got.size());
    assertEquals("high-complexity", got.get(0).checkId); // high sorts before medium
    assertEquals("deterministic", got.get(0).source);
    assertEquals(1.0, got.get(0).confidence);
    assertEquals("Complex function", got.get(0).checkTitle);
    assertEquals("ai", got.get(1).source);
    assertEquals("medium", got.get(1).severity);
  }

  @Test
  void userTokenIsUsedForGitHub() throws Exception {
    build(List.of(), null, 2, 50, Duration.ofMinutes(1)).create(URL, "user-token", 5L);
    verify(store, timeout(5000)).completeReview(eq("1"), any(), anyString());
    verify(github).fetchPullRequest(new PullRequestRef("acme", "app", 7), "user-token");
  }

  @Test
  void missingPullRequestFailsTheReview() throws Exception {
    when(github.fetchPullRequest(any(), any())).thenThrow(new GitHubException(404, "Not Found", false));
    build(List.of(), null, 2, 50, Duration.ofMinutes(1)).create(URL, null, null);
    verify(store, timeout(5000)).failReview("1", "pr_not_found", "Pull request not found, or it is in a private repository.");
  }

  @Test
  void brokenAnalyzerFailsTheReview() {
    StaticAnalyzer broken = files -> {
      throw new IllegalStateException("boom");
    };
    build(List.of(broken), null, 2, 50, Duration.ofMinutes(1)).create(URL, null, null);
    verify(store, timeout(5000)).failReview("1", "analysis_failed", "The code analysis failed unexpectedly.");
  }

  @Test
  void slowReviewTimesOut() throws Exception {
    when(github.fetchPullRequest(any(), any())).thenAnswer(inv -> {
      Thread.sleep(10_000);
      return null;
    });
    build(List.of(), null, 2, 50, Duration.ofMillis(200)).create(URL, null, null);
    verify(store, timeout(5000)).failReview("1", "timeout", "The review took too long and was stopped.");
  }

  @Test
  void invalidLinkIsRejected() {
    assertThrows(InvalidPrUrlException.class, () -> build(List.of(), null, 2, 50, Duration.ofMinutes(1)).create("nope", null, null));
  }

  @Test
  void fullQueueIsBusy() throws Exception {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    when(github.fetchPullRequest(any(), any())).thenAnswer(inv -> {
      started.countDown();
      release.await();
      return new PullRequestInfo("t", "a", URL, "open", "head1", "base1", 1, 1, 0);
    });
    ReviewService svc = build(List.of(), null, 1, 1, Duration.ofMinutes(1));

    svc.create(URL, null, null); // running
    started.await();
    svc.create(URL, null, null); // waiting in the queue
    assertThrows(BusyException.class, () -> svc.create(URL, null, null));
    release.countDown();
  }

  @Test
  void closedServiceRefusesWork() throws Exception {
    ReviewService svc = build(List.of(), null, 1, 1, Duration.ofMinutes(1));
    svc.close(Duration.ofSeconds(1));
    assertThrows(ShuttingDownException.class, () -> svc.create(URL, null, null));
    service = null;
  }

  @Test
  void customRulesBecomeAnAiSkill() throws Exception {
    when(rules.reviewRules("1")).thenReturn(List.of(
        new io.github.chxragsaxena.pullwise.backend.review.Rule("9", "No prints", "Never print.", "high", true)));
    ReviewProvider ai = input -> input.skill().id().equals("custom")
        ? List.of(new AiFinding("rule-9", "main.go", 2, 0, "e", "f", "w", "i", 0.9))
        : List.of();
    build(List.of(), ai, 2, 50, Duration.ofMinutes(1)).create(URL, null, 5L);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Finding>> saved = ArgumentCaptor.forClass(List.class);
    verify(store, timeout(5000)).completeReview(eq("1"), saved.capture(), eq("Review complete"));
    assertEquals("custom", saved.getValue().get(0).skillId);
    assertEquals("rule-9", saved.getValue().get(0).checkId); // titles are filled in when the review is read
    verify(github).fileContent(any(), eq("main.go"), eq("head1"), isNull());
  }
}
