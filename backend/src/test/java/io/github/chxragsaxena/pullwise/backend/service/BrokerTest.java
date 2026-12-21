package io.github.chxragsaxena.pullwise.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chxragsaxena.pullwise.backend.review.Event;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BrokerTest {

  static Event event(Status s) {
    return new Event(s, "msg", Instant.now());
  }

  @Test
  void subscribersGetEventsForTheirReviewOnly() throws Exception {
    Broker broker = new Broker();
    Broker.Subscription a = broker.subscribe("1");
    Broker.Subscription b = broker.subscribe("2");

    broker.publish("1", event(Status.ANALYZING));

    assertEquals(Status.ANALYZING, a.next(Duration.ofMillis(100)).status());
    assertNull(b.next(Duration.ofMillis(10)));
  }

  @Test
  void slowSubscriberIsDroppedAfterItsBufferFills() throws Exception {
    Broker broker = new Broker();
    Broker.Subscription sub = broker.subscribe("1");
    for (int i = 0; i < Broker.SUBSCRIBER_BUFFER + 1; i++) {
      broker.publish("1", event(Status.ANALYZING));
    }
    assertFalse(sub.isClosed()); // queued events can still be read
    for (int i = 0; i < Broker.SUBSCRIBER_BUFFER; i++) {
      sub.next(Duration.ofMillis(10));
    }
    assertTrue(sub.isClosed());
  }

  @Test
  void unsubscribedGetsNothing() throws Exception {
    Broker broker = new Broker();
    Broker.Subscription sub = broker.subscribe("1");
    broker.unsubscribe("1", sub);
    broker.publish("1", event(Status.ANALYZING));
    assertNull(sub.next(Duration.ofMillis(10)));
  }
}
