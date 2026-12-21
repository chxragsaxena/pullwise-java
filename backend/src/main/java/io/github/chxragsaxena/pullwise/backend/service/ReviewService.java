package io.github.chxragsaxena.pullwise.backend.service;

import io.github.chxragsaxena.pullwise.backend.ai.AiFinding;
import io.github.chxragsaxena.pullwise.backend.ai.ContextSnippet;
import io.github.chxragsaxena.pullwise.backend.ai.ReviewInput;
import io.github.chxragsaxena.pullwise.backend.ai.ReviewProvider;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PrFile;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PullRequestInfo;
import io.github.chxragsaxena.pullwise.backend.github.GitHubException;
import io.github.chxragsaxena.pullwise.backend.github.PullRequestRef;
import io.github.chxragsaxena.pullwise.backend.knowledge.KnowledgeClient;
import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import io.github.chxragsaxena.pullwise.backend.review.Event;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.PullRequest;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.ReviewFinishedException;
import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.review.Severity;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.rules.RuleSkills;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Accepts pull request links, runs reviews in the background and serves the results.
public class ReviewService {

  private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

  // Error codes stored on failed reviews and returned by the API.
  static final String CODE_PR_NOT_FOUND = "pr_not_found";
  static final String CODE_RATE_LIMITED = "github_rate_limited";
  static final String CODE_TIMEOUT = "timeout";
  static final String CODE_INTERRUPTED = "interrupted";
  static final String CODE_ANALYSIS_FAILED = "analysis_failed";
  static final String CODE_INTERNAL = "internal_error";

  static final int MAX_FILES_TO_ANALYZE = 100;
  static final int DOWNLOAD_CONCURRENCY = 5;

  private final ReviewStore store;
  private final RuleStore rules;
  private final GitHubClient github;
  private final List<Skill> skills;
  private final Map<String, Skill> skillsById = new HashMap<>();
  private final List<StaticAnalyzer> analyzers;
  private final ReviewProvider ai;
  private final RelatedCode related;
  private final int maxPending;
  private final Duration reviewTimeout;
  private final Broker broker = new Broker();

  // Workers run reviews one at a time each; the runner gives each review its own thread so it can time out.
  private final ExecutorService workers;
  private final ExecutorService runner = Executors.newVirtualThreadPerTaskExecutor();

  // Guarded by this: queue slots in use, and whether new work is refused.
  private int waiting;
  private boolean closed;
  private volatile boolean forcedStop;

  public ReviewService(ReviewStore store, RuleStore rules, GitHubClient github, List<Skill> skills,
      List<StaticAnalyzer> analyzers, ReviewProvider ai, KnowledgeClient knowledge,
      int maxConcurrent, int maxPending, Duration reviewTimeout) {
    this.store = store;
    this.rules = rules;
    this.github = github;
    this.skills = skills;
    for (Skill s : skills) {
      skillsById.put(s.id(), s);
    }
    this.analyzers = analyzers;
    this.ai = ai;
    this.related = knowledge == null ? null : new RelatedCode(knowledge, github);
    this.maxPending = maxPending > 0 ? maxPending : 50;
    this.reviewTimeout = reviewTimeout != null && !reviewTimeout.isZero() ? reviewTimeout : Duration.ofMinutes(5);
    this.workers = Executors.newFixedThreadPool(maxConcurrent > 0 ? maxConcurrent : 2, Thread.ofVirtual().factory());
  }

  public Broker broker() {
    return broker;
  }

  // One queued review. The GitHub token stays in memory only and is never stored.
  private class Job implements Runnable {
    final String id;
    final PullRequestRef ref;
    final String token;
    final Long viewerId;

    Job(String id, PullRequestRef ref, String token, Long viewerId) {
      this.id = id;
      this.ref = ref;
      this.token = token;
      this.viewerId = viewerId;
    }

    @Override
    public void run() {
      synchronized (ReviewService.this) {
        waiting--;
      }
      runJob(this);
    }
  }

  // Validates the link, records a queued review and starts it in the background.
  public Review create(String prUrl, String userToken, Long viewerId) {
    PullRequestRef ref = PullRequestRef.parseUrl(prUrl);
    if (ref == null) {
      throw new InvalidPrUrlException();
    }

    // Reserve a queue slot first so a refused request leaves no review behind.
    synchronized (this) {
      if (closed) {
        throw new ShuttingDownException();
      }
      if (waiting >= maxPending) {
        throw new BusyException();
      }
      waiting++;
    }

    Review rv;
    try {
      rv = store.createReview(ref.owner(), ref.repo(), ref.number(), viewerId);
    } catch (RuntimeException e) {
      synchronized (this) {
        waiting--;
      }
      throw e;
    }

    synchronized (this) {
      if (closed) {
        // Shutdown began while the record was being written; nobody will run it.
        waiting--;
        fail(rv.id, CODE_INTERRUPTED, "The server shut down before this review started.");
        throw new ShuttingDownException();
      }
      workers.execute(new Job(rv.id, ref, userToken, viewerId));
    }
    return rv;
  }

  // A review with its findings.
  public Review get(String id, Long viewerId) {
    Review rv = store.getReview(id, viewerId);
    Skill custom = customSkill(id, rv.findings);
    for (Finding f : rv.findings) {
      enrich(f, custom);
    }
    return rv;
  }

  // Recent reviews, newest first. limit is clamped to 1..50 (default 20).
  public List<Review> list(int limit, Long viewerId) {
    if (limit <= 0) {
      limit = 20;
    } else if (limit > 50) {
      limit = 50;
    }
    return store.listReviews(viewerId, limit);
  }

  // One finding with its lesson text.
  public FindingDetail getFinding(String reviewId, String findingId, Long viewerId) {
    Finding f = store.getFinding(reviewId, findingId, viewerId);
    Skill custom = customSkill(reviewId, List.of(f));
    enrich(f, custom);

    FindingDetail.Lesson lesson = null;
    if (!f.lesson.isEmpty()) {
      Skill sk = skillById(f.skillId, custom);
      String markdown = sk == null ? null : sk.lesson(f.lesson);
      if (markdown != null) {
        lesson = new FindingDetail.Lesson(f.lesson, markdown);
      } else if (sk != null) {
        log.warn("lesson unavailable: skill={} lesson={}", f.skillId, f.lesson);
      }
    }
    return new FindingDetail(f, lesson);
  }

  // A live view of one review's status changes; events is null when the review is already finished.
  public record Stream(Event current, Broker.Subscription events, Runnable close) {}

  // Subscribes before reading the current status, so no change is missed (one may repeat).
  public Stream watch(String id, Long viewerId) {
    Broker.Subscription sub = broker.subscribe(id);
    Review rv;
    try {
      rv = store.getReview(id, viewerId);
    } catch (RuntimeException e) {
      broker.unsubscribe(id, sub);
      throw e;
    }
    Event current = new Event(rv.status, rv.statusMessage, rv.statusAt);
    if (rv.status.isTerminal()) {
      broker.unsubscribe(id, sub);
      return new Stream(current, null, () -> { });
    }
    return new Stream(current, sub, () -> broker.unsubscribe(id, sub));
  }

  // Stops accepting reviews and waits for running ones; after the grace period it interrupts them.
  public void close(Duration grace) throws InterruptedException {
    synchronized (this) {
      closed = true;
    }
    workers.shutdown();
    if (!workers.awaitTermination(grace.toMillis(), TimeUnit.MILLISECONDS)) {
      forcedStop = true;
      for (Runnable r : workers.shutdownNow()) {
        if (r instanceof Job j) {
          fail(j.id, CODE_INTERRUPTED, "The server shut down before this review started.");
        }
      }
      workers.awaitTermination(30, TimeUnit.SECONDS);
    }
    runner.shutdownNow();
  }

  // Processes one review and always leaves it finished: completed or failed.
  private void runJob(Job job) {
    if (forcedStop) {
      fail(job.id, CODE_INTERRUPTED, "The server shut down before this review started.");
      return;
    }
    Future<Outcome> future = runner.submit(() -> execute(job));
    try {
      Outcome out = future.get(reviewTimeout.toMillis(), TimeUnit.MILLISECONDS);
      complete(job.id, out.findings, out.message);
    } catch (TimeoutException e) {
      future.cancel(true);
      log.info("review timed out: review={}", job.id);
      fail(job.id, CODE_TIMEOUT, "The review took too long and was stopped.");
    } catch (InterruptedException e) {
      future.cancel(true);
      fail(job.id, CODE_INTERRUPTED, "The server shut down while this review was running. Please start it again.");
    } catch (ExecutionException e) {
      failWith(job.id, e.getCause());
    } catch (RuntimeException e) {
      failWith(job.id, e);
    }
  }

  // The findings of a finished pipeline and its closing message.
  private record Outcome(List<Finding> findings, String message) {}

  // Runs the pipeline stages: fetch, download, static analysis, AI review.
  private Outcome execute(Job job) throws Exception {
    String id = job.id;
    transition(id, Status.FETCHING_PR, "Fetching the pull request and its diff from GitHub");

    PullRequestInfo pr = github.fetchPullRequest(job.ref, job.token);
    store.savePullRequest(id, toDomain(job.ref, pr));
    List<PrFile> files = github.listFiles(job.ref, job.token);

    List<PrFile> reviewable = reviewableFiles(files);
    Map<String, Skill> selected = selectSkills(reviewable);
    addCustomRules(id, selected);
    if (selected.isEmpty()) {
      return new Outcome(List.of(), "No changed files in a supported language, so there was nothing to check");
    }

    List<PrFile> analyzed = reviewable;
    int skipped = 0;
    if (analyzed.size() > MAX_FILES_TO_ANALYZE) {
      skipped = analyzed.size() - MAX_FILES_TO_ANALYZE;
      analyzed = analyzed.subList(0, MAX_FILES_TO_ANALYZE);
    }

    List<ChangedFile> inputs = download(job, pr.headSha(), analyzed);
    transition(id, Status.ANALYZING,
        "Running static analysis on " + inputs.size() + " changed " + plural(inputs.size(), "file", "files"));

    List<Finding> raw = new ArrayList<>();
    for (StaticAnalyzer a : analyzers) {
      try {
        raw.addAll(a.analyze(inputs));
      } catch (RuntimeException e) {
        throw new AnalysisException(e);
      }
    }
    // Analyzers read whole files; only findings on code this pull request changed are worth reporting.
    Scope.Scoped scoped = Scope.scopeToChanges(raw, inputs);
    int outOfScope = scoped.dropped();
    List<Finding> findings = normalize(scoped.kept(), selected, false);

    if (ai != null && hasAiCheck(selected)) {
      transition(id, Status.REVIEWING, "Reviewing in context");
      List<ContextSnippet> context = relatedCode(job, pr, inputs);
      Scope.Scoped aiScoped = Scope.scopeToChanges(runAi(selected, inputs, context), inputs);
      outOfScope += aiScoped.dropped();
      findings.addAll(normalize(aiScoped.kept(), selected, true));
    }
    sortFindings(findings);

    String closing = "Review complete";
    if (skipped > 0) {
      closing = "Review complete. Analyzed " + analyzed.size() + " of " + reviewable.size()
          + " source files; the rest were skipped";
    }
    if (outOfScope > 0) {
      closing += ". Left out " + outOfScope + " " + plural(outOfScope, "finding", "findings")
          + " in code this pull request did not change";
    }
    return new Outcome(findings, closing);
  }

  // Files in a language we review that still exist after the pull request.
  private static List<PrFile> reviewableFiles(List<PrFile> files) {
    List<PrFile> out = new ArrayList<>();
    for (PrFile f : files) {
      if (!f.status().equals("removed") && !Languages.detect(f.path()).isEmpty()) {
        out.add(f);
      }
    }
    return out;
  }

  // The skills that cover at least one changed language.
  private Map<String, Skill> selectSkills(List<PrFile> files) {
    Set<String> present = new HashSet<>();
    for (PrFile f : files) {
      present.add(Languages.detect(f.path()));
    }
    Map<String, Skill> selected = new LinkedHashMap<>();
    for (Skill sk : skills) {
      for (String language : present) {
        if (sk.appliesTo(language)) {
          selected.put(sk.id(), sk);
          break;
        }
      }
    }
    return selected;
  }

  // Adds the owner's own rules as an AI skill; a failure only skips them.
  private void addCustomRules(String reviewId, Map<String, Skill> selected) {
    if (ai == null) {
      return;
    }
    try {
      Skill custom = RuleSkills.skill(rules.reviewRules(reviewId));
      if (custom != null) {
        selected.put(custom.id(), custom);
      }
    } catch (RuntimeException e) {
      log.warn("could not read the review's rules; skipping them: review={}", reviewId, e);
    }
  }

  // Downloads file contents at the head commit, a few at a time; oversized files are skipped.
  private List<ChangedFile> download(Job job, String sha, List<PrFile> files) throws Exception {
    try (ExecutorService pool = Executors.newFixedThreadPool(DOWNLOAD_CONCURRENCY, Thread.ofVirtual().factory())) {
      List<Future<ChangedFile>> futures = new ArrayList<>();
      for (PrFile f : files) {
        futures.add(pool.submit(() -> downloadOne(job, sha, f)));
      }
      List<ChangedFile> out = new ArrayList<>();
      for (Future<ChangedFile> future : futures) {
        try {
          ChangedFile file = future.get();
          if (file != null) {
            out.add(file);
          }
        } catch (ExecutionException e) {
          pool.shutdownNow();
          throw (Exception) e.getCause();
        }
      }
      return out;
    }
  }

  private ChangedFile downloadOne(Job job, String sha, PrFile f) throws Exception {
    try {
      String content = github.fileContent(job.ref, f.path(), sha, job.token);
      return new ChangedFile(f.path(), Languages.detect(f.path()), f.patch(), content);
    } catch (GitHubException e) {
      if (e.isTooLarge()) {
        log.info("skipping oversized file: {}", f.path());
        return null;
      }
      throw e;
    }
  }

  private static boolean hasAiCheck(Map<String, Skill> selected) {
    for (Skill sk : selected.values()) {
      for (Check c : sk.checks()) {
        if (c.kind().equals(Check.KIND_AI)) {
          return true;
        }
      }
    }
    return false;
  }

  // Related code from the knowledge service; any failure means reviewing without it.
  private List<ContextSnippet> relatedCode(Job job, PullRequestInfo pr, List<ChangedFile> changed) {
    if (related == null) {
      return List.of();
    }
    String tenant = KnowledgeClient.tenant(job.viewerId == null ? "" : job.viewerId.toString());
    String repo = (job.ref.owner() + "/" + job.ref.repo()).toLowerCase(Locale.ROOT);
    String sha = pr.baseSha() == null || pr.baseSha().isEmpty() ? pr.headSha() : pr.baseSha();
    try {
      return related.find(tenant, repo, job.ref, sha, job.token, changed, "review-" + job.id);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return List.of();
    } catch (Exception e) {
      log.warn("could not get repository context; reviewing without it: review={} repo={}: {}", job.id, repo, e.getMessage());
      return List.of();
    }
  }

  // Evaluates each skill's AI checks; a provider error is logged and skipped, not fatal.
  private List<Finding> runAi(Map<String, Skill> selected, List<ChangedFile> files, List<ContextSnippet> context)
      throws InterruptedException {
    List<Finding> out = new ArrayList<>();
    for (Skill sk : orderedSkills(selected)) {
      List<Check> checks = new ArrayList<>();
      for (Check c : sk.checks()) {
        if (c.kind().equals(Check.KIND_AI)) {
          checks.add(c);
        }
      }
      if (checks.isEmpty()) {
        continue;
      }

      List<ChangedFile> skillFiles = new ArrayList<>();
      for (ChangedFile f : files) {
        if (sk.appliesTo(f.language())) {
          skillFiles.add(f);
        }
      }
      if (skillFiles.isEmpty()) {
        continue;
      }

      List<AiFinding> found;
      try {
        found = ai.review(new ReviewInput(sk, checks, skillFiles, context));
      } catch (InterruptedException e) {
        throw e;
      } catch (Exception e) {
        log.warn("ai review pass failed; continuing with deterministic findings only: skill={}: {}", sk.id(), e.getMessage());
        continue;
      }
      for (AiFinding a : found) {
        Finding f = new Finding();
        f.skillId = sk.id();
        f.checkId = a.checkId();
        f.file = a.file();
        f.line = a.line();
        f.endLine = a.endLine();
        f.evidence = a.evidence();
        f.found = a.found();
        f.why = a.why();
        f.improvement = a.improvement();
        f.confidence = a.confidence();
        out.add(f);
      }
    }
    return out;
  }

  // The user's own rules first, so a rate limit never drops them; then by id.
  static List<Skill> orderedSkills(Map<String, Skill> selected) {
    List<Skill> out = new ArrayList<>(selected.values());
    out.sort(Comparator.comparing((Skill s) -> !s.id().equals(RuleSkills.SKILL_ID)).thenComparing(Skill::id));
    return out;
  }

  // Turns raw findings into stored ones, dropping any whose check is unknown or of the wrong kind.
  private List<Finding> normalize(List<Finding> raw, Map<String, Skill> selected, boolean fromAi) {
    String wantKind = fromAi ? Check.KIND_AI : Check.KIND_DETERMINISTIC;
    List<Finding> out = new ArrayList<>();
    for (Finding f : raw) {
      Skill sk = selected.get(f.skillId);
      Check check = sk == null ? null : sk.check(f.checkId);
      if (check == null || !check.kind().equals(wantKind)) {
        log.warn("dropping finding for an unknown or wrong-kind check: skill={} check={}", f.skillId, f.checkId);
        continue;
      }

      f.source = fromAi ? Finding.SOURCE_AI : Finding.SOURCE_DETERMINISTIC;
      if (!fromAi) {
        f.confidence = 1;
      }
      f.severity = check.severity();
      f.lesson = check.lesson() == null ? "" : check.lesson();
      enrich(f, null);
      String problem = f.validate();
      if (problem != null) {
        log.warn("dropping invalid finding: {}", problem);
        continue;
      }
      out.add(f);
    }
    return out;
  }

  // Orders findings by severity, then file and line.
  static void sortFindings(List<Finding> findings) {
    findings.sort(Comparator.comparingInt((Finding f) -> severityRank(f.severity))
        .thenComparing(f -> f.file)
        .thenComparingInt(f -> f.line));
  }

  static int severityRank(String severity) {
    return switch (severity) {
      case Severity.CRITICAL -> 0;
      case Severity.HIGH -> 1;
      case Severity.MEDIUM -> 2;
      default -> 3;
    };
  }

  // The review's own-standards skill, if any finding came from it.
  private Skill customSkill(String reviewId, List<Finding> findings) {
    boolean any = findings.stream().anyMatch(f -> f.skillId.equals(RuleSkills.SKILL_ID));
    if (!any) {
      return null;
    }
    try {
      List<Rule> rs = rules.reviewRules(reviewId);
      return RuleSkills.skill(rs);
    } catch (RuntimeException e) {
      log.warn("could not read the review's rules: review={}", reviewId, e);
      return null;
    }
  }

  // A built-in skill, or the review's custom one, or null.
  private Skill skillById(String id, Skill custom) {
    Skill sk = skillsById.get(id);
    if (sk == null && custom != null && custom.id().equals(id)) {
      sk = custom;
    }
    return sk;
  }

  // Fills display names from skill definitions, which the database does not store.
  private void enrich(Finding f, Skill custom) {
    Skill sk = skillById(f.skillId, custom);
    if (sk != null) {
      f.skillName = sk.name();
      Check c = sk.check(f.checkId);
      if (c != null) {
        f.checkTitle = c.title();
      }
    }
    if (f.skillName == null || f.skillName.isEmpty()) {
      f.skillName = f.skillId;
    }
    if (f.checkTitle == null || f.checkTitle.isEmpty()) {
      f.checkTitle = f.checkId;
    }
  }

  // Records a new status and tells live subscribers.
  private void transition(String id, Status status, String message) {
    store.setStatus(id, status, message);
    broker.publish(id, new Event(status, message, Instant.now()));
  }

  // Saves the findings and marks the review done.
  private void complete(String id, List<Finding> findings, String message) {
    try {
      store.completeReview(id, findings, message);
    } catch (RuntimeException e) {
      log.error("could not save completed review: review={}", id, e);
      fail(id, CODE_INTERNAL, "The review finished but its results could not be saved.");
      return;
    }
    broker.publish(id, new Event(Status.COMPLETED, message, Instant.now()));
  }

  // Marks the review failed with the code and message that match the error.
  private void failWith(String id, Throwable err) {
    String code = CODE_INTERNAL;
    String message = "The review failed unexpectedly.";
    if (err instanceof GitHubException g && g.isNotFound()) {
      code = CODE_PR_NOT_FOUND;
      message = "Pull request not found, or it is in a private repository.";
    } else if (err instanceof GitHubException g && g.rateLimited) {
      code = CODE_RATE_LIMITED;
      message = "GitHub's rate limit was reached. Please try again in a few minutes.";
    } else if (err instanceof InterruptedException) {
      code = CODE_INTERRUPTED;
      message = "The server shut down while this review was running. Please start it again.";
    } else if (err instanceof AnalysisException) {
      code = CODE_ANALYSIS_FAILED;
      message = "The code analysis failed unexpectedly.";
    }

    if (code.equals(CODE_INTERNAL)) {
      log.error("review failed: review={}", id, err);
    } else {
      log.info("review failed: review={} code={}: {}", id, code, err.getMessage());
    }
    fail(id, code, message);
  }

  // Marks the review failed and tells live subscribers.
  private void fail(String id, String code, String message) {
    try {
      store.failReview(id, code, message);
    } catch (ReviewFinishedException e) {
      return;
    } catch (RuntimeException e) {
      log.error("could not record failed review: review={}", id, e);
      return;
    }
    broker.publish(id, new Event(Status.FAILED, message, Instant.now()));
  }

  private static PullRequest toDomain(PullRequestRef ref, PullRequestInfo pr) {
    PullRequest out = new PullRequest();
    out.owner = ref.owner();
    out.repo = ref.repo();
    out.number = ref.number();
    out.title = pr.title();
    out.author = pr.author();
    out.url = pr.url();
    out.state = pr.state();
    out.headSha = pr.headSha();
    out.filesChanged = pr.filesChanged();
    out.additions = pr.additions();
    out.deletions = pr.deletions();
    return out;
  }

  private static String plural(int n, String one, String many) {
    return n == 1 ? one : many;
  }
}
