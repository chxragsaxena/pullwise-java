package io.github.chxragsaxena.pullwise.backend.api;

import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

// A token bucket per client address: perMinute requests on average, with bursts up to burst.
public class Limiter {

  private final double ratePerSecond;
  private final double burst;
  private final Map<String, Bucket> buckets = new HashMap<>();
  private long lastSweepNanos = System.nanoTime();

  private static class Bucket {
    double tokens;
    long lastNanos;
  }

  public Limiter(int perMinute, int burst) {
    this.ratePerSecond = perMinute / 60.0;
    this.burst = burst;
  }

  // A limiter, or null when the limit is turned off.
  public static Limiter of(int perMinute, int burst) {
    return perMinute > 0 && burst > 0 ? new Limiter(perMinute, burst) : null;
  }

  // Null if the request may go ahead, otherwise how long to wait.
  public synchronized Duration allow(String key) {
    return allow(key, System.nanoTime());
  }

  synchronized Duration allow(String key, long nowNanos) {
    sweep(nowNanos);
    Bucket b = buckets.get(key);
    if (b == null) {
      b = new Bucket();
      b.tokens = burst;
      b.lastNanos = nowNanos;
      buckets.put(key, b);
    }
    double elapsed = (nowNanos - b.lastNanos) / 1e9;
    b.tokens = Math.min(burst, b.tokens + elapsed * ratePerSecond);
    b.lastNanos = nowNanos;

    if (b.tokens >= 1) {
      b.tokens--;
      return null;
    }
    return Duration.ofMillis((long) ((1 - b.tokens) / ratePerSecond * 1000));
  }

  // Once a minute, forgets clients whose bucket has refilled completely.
  private void sweep(long nowNanos) {
    if (nowNanos - lastSweepNanos < 60_000_000_000L) {
      return;
    }
    lastSweepNanos = nowNanos;
    double idleSeconds = burst / ratePerSecond;
    Iterator<Bucket> it = buckets.values().iterator();
    while (it.hasNext()) {
      if ((nowNanos - it.next().lastNanos) / 1e9 > idleSeconds) {
        it.remove();
      }
    }
  }

  // The Retry-After value for a wait: whole seconds, rounded up past the wait.
  public static String retryAfter(Duration wait) {
    return String.valueOf(wait.toSeconds() + 1);
  }
}
