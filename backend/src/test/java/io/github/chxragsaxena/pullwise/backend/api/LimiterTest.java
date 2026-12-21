package io.github.chxragsaxena.pullwise.backend.api;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class LimiterTest {

  @Test
  void burstThenWaitThenRefill() {
    Limiter limiter = new Limiter(60, 2); // one per second, bursts of two
    long now = 0;
    assertNull(limiter.allow("ip", now));
    assertNull(limiter.allow("ip", now));
    assertNotNull(limiter.allow("ip", now));
    assertNull(limiter.allow("other", now)); // each client has its own bucket
    assertNull(limiter.allow("ip", now + 1_000_000_000L));
  }

  @Test
  void zeroRateTurnsTheLimitOff() {
    assertNull(Limiter.of(0, 5));
  }
}
