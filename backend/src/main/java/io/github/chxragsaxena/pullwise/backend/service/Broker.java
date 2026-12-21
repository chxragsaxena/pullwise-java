package io.github.chxragsaxena.pullwise.backend.service;

import io.github.chxragsaxena.pullwise.backend.review.Event;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

// Fans review status events out to live subscribers, in memory.
public class Broker {

  // How many undelivered events a subscriber may lag by before it is dropped.
  static final int SUBSCRIBER_BUFFER = 16;

  // One listener's queue of events for one review.
  public static class Subscription {
    private final BlockingQueue<Event> queue = new ArrayBlockingQueue<>(SUBSCRIBER_BUFFER);
    private volatile boolean dropped;

    // The next event, or null if none arrived within the wait.
    public Event next(Duration wait) throws InterruptedException {
      return queue.poll(wait.toMillis(), TimeUnit.MILLISECONDS);
    }

    // True once the subscriber fell behind and every queued event was read.
    public boolean isClosed() {
      return dropped && queue.isEmpty();
    }
  }

  private final Map<String, Set<Subscription>> subs = new HashMap<>();

  public synchronized Subscription subscribe(String reviewId) {
    Subscription sub = new Subscription();
    subs.computeIfAbsent(reviewId, k -> new HashSet<>()).add(sub);
    return sub;
  }

  public synchronized void unsubscribe(String reviewId, Subscription sub) {
    Set<Subscription> set = subs.get(reviewId);
    if (set == null) {
      return;
    }
    set.remove(sub);
    if (set.isEmpty()) {
      subs.remove(reviewId);
    }
  }

  // Delivers an event to every subscriber of the review without blocking.
  public synchronized void publish(String reviewId, Event event) {
    Set<Subscription> set = subs.get(reviewId);
    if (set == null) {
      return;
    }
    for (Subscription sub : Set.copyOf(set)) {
      if (!sub.queue.offer(event)) {
        // Too slow: drop it, the client will reconnect.
        sub.dropped = true;
        unsubscribe(reviewId, sub);
      }
    }
  }
}
