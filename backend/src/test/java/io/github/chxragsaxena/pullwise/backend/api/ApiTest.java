package io.github.chxragsaxena.pullwise.backend.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.chxragsaxena.pullwise.backend.ask.AskService;
import io.github.chxragsaxena.pullwise.backend.config.Settings;
import io.github.chxragsaxena.pullwise.backend.review.Event;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.NotFoundException;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.service.InvalidPrUrlException;
import io.github.chxragsaxena.pullwise.backend.service.ReviewService;
import io.github.chxragsaxena.pullwise.backend.store.RepoHistoryStore;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiTest {

  static final ReviewService reviews = mock(ReviewService.class);
  static final ReviewStore store = mock(ReviewStore.class);
  static final AskService ask = mock(AskService.class);

  @TestConfiguration
  static class TestApp {
    @Bean
    App app() {
      Settings settings = Settings.load(Map.of("DATABASE_URL", "postgres://unused/db"));
      return new App(settings, reviews, store, mock(RuleStore.class), mock(RepoHistoryStore.class), null, ask);
    }
  }

  @Autowired
  MockMvc mvc;

  static Review review(Status status) {
    Review r = new Review();
    r.id = "12";
    r.status = status;
    r.statusMessage = "Waiting to start";
    r.statusAt = Instant.parse("2025-01-02T03:04:05.678Z");
    r.createdAt = Instant.parse("2025-01-02T03:04:05.678Z");
    r.pullRequest.owner = "acme";
    r.pullRequest.repo = "app";
    r.pullRequest.number = 7;
    return r;
  }

  @BeforeEach
  void resetMocks() {
    reset(reviews, store, ask);
  }

  @Test
  void healthAndSafeHeaders() throws Exception {
    mvc.perform(get("/healthz"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("ok"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("Cache-Control", "no-store"));
  }

  @Test
  void readinessFollowsTheDatabase() throws Exception {
    when(store.isReachable()).thenReturn(false);
    mvc.perform(get("/readyz")).andExpect(status().is(503)).andExpect(jsonPath("$.error.code").value("not_ready"));
  }

  @Test
  void unknownRouteAndWrongMethodUseTheErrorShape() throws Exception {
    mvc.perform(get("/nope")).andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("not_found"));
    mvc.perform(delete("/api/reviews"))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(header().string("Allow", "GET, POST"))
        .andExpect(jsonPath("$.error.code").value("method_not_allowed"));
  }

  @Test
  void createChecksTheBody() throws Exception {
    mvc.perform(post("/api/reviews").contentType(MediaType.TEXT_PLAIN).content("x"))
        .andExpect(status().isUnsupportedMediaType());
    mvc.perform(post("/api/reviews").contentType(MediaType.APPLICATION_JSON).content("{nope"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("invalid_request"));
    mvc.perform(post("/api/reviews").contentType(MediaType.APPLICATION_JSON).content("{} {}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.message").value("The request body must contain a single JSON value."));
  }

  @Test
  void createRejectsABadLink() throws Exception {
    when(reviews.create(eq("nope"), any(), any())).thenThrow(new InvalidPrUrlException());
    mvc.perform(post("/api/reviews").contentType(MediaType.APPLICATION_JSON).content("{\"prUrl\":\"nope\"}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("invalid_pr_url"));
  }

  @Test
  void createReturnsTheQueuedReview() throws Exception {
    when(reviews.create(anyString(), any(), any())).thenReturn(review(Status.QUEUED));
    mvc.perform(post("/api/reviews").contentType("application/json; charset=utf-8")
            .content("{\"prUrl\":\"https://github.com/acme/app/pull/7\"}"))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.id").value("12"))
        .andExpect(jsonPath("$.status").value("queued"))
        .andExpect(jsonPath("$.pullRequest.owner").value("acme"))
        .andExpect(jsonPath("$.counts.critical").value(0))
        .andExpect(jsonPath("$.createdAt").value("2025-01-02T03:04:05Z"))
        .andExpect(jsonPath("$.completedAt").isEmpty());
  }

  @Test
  void reviewWithFindings() throws Exception {
    Review r = review(Status.COMPLETED);
    Finding f = new Finding();
    f.id = "3";
    f.line = 0;
    f.lesson = "";
    r.findings = List.of(f);
    when(reviews.get(eq("12"), any())).thenReturn(r);
    mvc.perform(get("/api/reviews/12"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.error").isEmpty())
        .andExpect(jsonPath("$.findings[0].id").value("3"))
        .andExpect(jsonPath("$.findings[0].line").isEmpty())
        .andExpect(jsonPath("$.findings[0].lessonId").isEmpty());
  }

  @Test
  void missingReviewAndBadLimit() throws Exception {
    when(reviews.get(eq("99"), any())).thenThrow(new NotFoundException("review not found"));
    mvc.perform(get("/api/reviews/99")).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error.code").value("review_not_found"));
    mvc.perform(get("/api/reviews?limit=x")).andExpect(status().isBadRequest());
    when(reviews.list(anyInt(), any())).thenReturn(List.of(review(Status.QUEUED)));
    mvc.perform(get("/api/reviews?limit=5")).andExpect(status().isOk()).andExpect(jsonPath("$.reviews[0].id").value("12"));
  }

  @Test
  void finishedReviewStreamsOneEvent() throws Exception {
    Event done = new Event(Status.COMPLETED, "Review complete", Instant.parse("2025-01-02T03:04:05Z"));
    when(reviews.watch(eq("12"), any())).thenReturn(new ReviewService.Stream(done, null, () -> { }));
    mvc.perform(get("/api/reviews/12/events"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "text/event-stream"))
        .andExpect(content().string(
            "event: status\ndata: {\"status\":\"completed\",\"message\":\"Review complete\",\"at\":\"2025-01-02T03:04:05Z\"}\n\n"));
  }

  @Test
  void signedOutUser() throws Exception {
    mvc.perform(get("/auth/me")).andExpect(status().isOk()).andExpect(jsonPath("$.user").isEmpty());
    mvc.perform(get("/api/rules")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/repos/recent")).andExpect(status().isOk()).andExpect(jsonPath("$.repos").isEmpty());
    mvc.perform(get("/auth/github/login")).andExpect(status().is(503)).andExpect(jsonPath("$.error.code").value("auth_disabled"));
    mvc.perform(post("/auth/logout")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
  }

  @Test
  void askWithoutKnowledgeIsUnavailable() throws Exception {
    when(ask.ask(any(), any(), any())).thenThrow(new AskService.UnavailableException());
    mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"repo\":\"a/b\",\"question\":\"q\"}"))
        .andExpect(status().is(503)).andExpect(jsonPath("$.error.code").value("ask_unavailable"));
  }
}
