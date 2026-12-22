package io.github.chxragsaxena.pullwise.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient.PullRequestInfo;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

// 500 reviews arrive at once with 2 workers and a queue of 50; run with LOAD=1.
@EnabledIfEnvironmentVariable(named = "LOAD", matches = "1")
class LoadSheddingTest {

  @Test
  void burstIsShedNotLost() throws Exception {
    int burst = 500;
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger ids = new AtomicInteger();

    ReviewStore store = mock(ReviewStore.class);
    RuleStore rules = mock(RuleStore.class);
    GitHubClient github = mock(GitHubClient.class);
    when(store.createReview(anyString(), anyString(), anyInt(), any())).thenAnswer(call -> {
      Review r = new Review();
      r.id = String.valueOf(ids.incrementAndGet());
      return r;
    });
    when(rules.reviewRules(anyString())).thenReturn(List.of());
    // Every review is held open until the burst is over.
    when(github.fetchPullRequest(any(), any())).thenAnswer(call -> {
      release.await();
      return new PullRequestInfo("t", "a", "u", "open", "h", "b", 0, 0, 0);
    });
    when(github.listFiles(any(), any())).thenReturn(List.of());

    ReviewService service = new ReviewService(store, rules, github, List.of(ReviewServiceTest.goSkill()), List.of(),
        null, null, 2, 50, Duration.ofMinutes(1));

    AtomicInteger accepted = new AtomicInteger();
    AtomicInteger refused = new AtomicInteger();
    AtomicInteger other = new AtomicInteger();
    List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
    CountDownLatch start = new CountDownLatch(1);
    List<Thread> threads = new ArrayList<>();
    for (int i = 0; i < burst; i++) {
      threads.add(Thread.ofVirtual().start(() -> {
        try {
          start.await();
          long t = System.nanoTime();
          try {
            service.create("https://github.com/acme/app/pull/7", "", null);
            accepted.incrementAndGet();
          } catch (BusyException e) {
            refused.incrementAndGet();
          } finally {
            latencies.add(System.nanoTime() - t);
          }
        } catch (Exception e) {
          other.incrementAndGet();
        }
      }));
    }
    long t0 = System.nanoTime();
    start.countDown();
    for (Thread t : threads) {
      t.join();
    }
    long burstMs = (System.nanoTime() - t0) / 1_000_000;
    release.countDown();

    // Every accepted review must still finish.
    verify(store, timeout(30_000).times(accepted.get())).completeReview(anyString(), any(), anyString());
    service.close(Duration.ofSeconds(5));

    List<Long> sorted = new ArrayList<>(latencies);
    Collections.sort(sorted);
    System.out.printf("burst=%d in %d ms: accepted=%d refused=%d other=%d create p50=%.2f ms p95=%.2f ms max=%.2f ms%n",
        burst, burstMs, accepted.get(), refused.get(), other.get(),
        sorted.get(sorted.size() / 2) / 1e6, sorted.get((int) (sorted.size() * 0.95)) / 1e6, sorted.get(sorted.size() - 1) / 1e6);
    assertEquals(0, other.get());
    assertEquals(burst, accepted.get() + refused.get());
    assertEquals(52, accepted.get());
  }
}
