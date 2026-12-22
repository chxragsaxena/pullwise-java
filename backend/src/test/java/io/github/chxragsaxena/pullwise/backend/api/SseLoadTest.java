package io.github.chxragsaxena.pullwise.backend.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.chxragsaxena.pullwise.backend.ask.AskService;
import io.github.chxragsaxena.pullwise.backend.config.Settings;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PullRequestInfo;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.service.ReviewService;
import io.github.chxragsaxena.pullwise.backend.skills.Check;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import io.github.chxragsaxena.pullwise.backend.store.RepoHistoryStore;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

// N clients watch one review over real sockets; the review finishes and every client must get the final status.
// Run with LOAD=1 (and SSE_CLIENTS, default 1000) on Linux.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "LOAD", matches = "1")
class SseLoadTest {

  static final CountDownLatch release = new CountDownLatch(1);
  static ReviewService reviews;

  @TestConfiguration
  static class TestApp {
    @Bean
    App app() throws Exception {
      ReviewStore store = mock(ReviewStore.class);
      GitHubClient github = mock(GitHubClient.class);
      RuleStore rules = mock(RuleStore.class);
      Review queued = new Review();
      queued.id = "1";
      queued.status = Status.QUEUED;
      queued.statusAt = Instant.now();
      queued.createdAt = Instant.now();
      when(store.createReview(anyString(), anyString(), anyInt(), any())).thenReturn(queued);
      when(store.getReview(anyString(), any())).thenReturn(queued);
      when(rules.reviewRules(anyString())).thenReturn(List.of());
      // The review waits until every client is connected.
      when(github.fetchPullRequest(any(), any())).thenAnswer(call -> {
        release.await();
        return new PullRequestInfo("t", "a", "u", "open", "h", "b", 0, 0, 0);
      });
      when(github.listFiles(any(), any())).thenReturn(List.of());
      Skill go = new Skill("go", "Go", 1, List.of("go"), "",
          List.of(new Check("naming", "Names", Check.KIND_AI, "", 0, "medium", "")), Map.of());
      reviews = new ReviewService(store, rules, github, List.of(go), List.of(), null, null, 2, 50, Duration.ofMinutes(5));
      Settings settings = Settings.load(Map.of("DATABASE_URL", "postgres://unused/db", "CREATE_RATE_PER_MINUTE", "0"));
      return new App(settings, reviews, store, rules, mock(RepoHistoryStore.class), null, mock(AskService.class));
    }
  }

  @LocalServerPort
  int port;

  @Test
  void everyClientGetsTheFinalStatus() throws Exception {
    int clients = Integer.parseInt(System.getenv().getOrDefault("SSE_CLIENTS", "1000"));
    String id = reviews.create("https://github.com/acme/app/pull/7", "", null).id;
    URI uri = URI.create("http://127.0.0.1:" + port + "/api/reviews/" + id + "/events");
    HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    CountDownLatch connected = new CountDownLatch(clients);
    CountDownLatch finished = new CountDownLatch(clients);
    AtomicInteger delivered = new AtomicInteger();
    AtomicInteger failed = new AtomicInteger();
    List<Long> connectMs = Collections.synchronizedList(new ArrayList<>());
    List<Long> finalMs = Collections.synchronizedList(new ArrayList<>());
    long[] releasedAt = {0};

    for (int i = 0; i < clients; i++) {
      Thread.ofVirtual().start(() -> {
        long start = System.nanoTime();
        boolean counted = false;
        try {
          HttpResponse<java.util.stream.Stream<String>> response =
              http.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofLines());
          var lines = response.body().iterator();
          while (lines.hasNext()) {
            String line = lines.next();
            if (!counted && line.startsWith("data:")) {
              connectMs.add((System.nanoTime() - start) / 1_000_000);
              connected.countDown();
              counted = true;
            }
            if (line.contains("\"status\":\"completed\"")) {
              finalMs.add((System.nanoTime() - releasedAt[0]) / 1_000_000);
              delivered.incrementAndGet();
              break;
            }
          }
        } catch (Exception e) {
          failed.incrementAndGet();
        } finally {
          if (!counted) {
            connected.countDown();
          }
          finished.countDown();
        }
      });
    }

    connected.await(120, TimeUnit.SECONDS);
    releasedAt[0] = System.nanoTime();
    release.countDown();
    finished.await(120, TimeUnit.SECONDS);

    System.out.printf("clients=%d delivered=%d failed=%d connect p95=%d ms final status p50/p95/max=%d/%d/%d ms%n",
        clients, delivered.get(), failed.get(), pct(connectMs, 0.95), pct(finalMs, 0.5), pct(finalMs, 0.95), pct(finalMs, 1.0));
    assertEquals(clients, delivered.get());
  }

  static long pct(List<Long> values, double p) {
    List<Long> sorted = new ArrayList<>(values);
    if (sorted.isEmpty()) {
      return -1;
    }
    Collections.sort(sorted);
    return sorted.get(Math.min(sorted.size() - 1, (int) (sorted.size() * p)));
  }
}
