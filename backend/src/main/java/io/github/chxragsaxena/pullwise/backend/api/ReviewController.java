package io.github.chxragsaxena.pullwise.backend.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.review.Event;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.Status;
import io.github.chxragsaxena.pullwise.backend.service.ReviewService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Starting reviews, reading them, and streaming their progress.
@RestController
public class ReviewController {

  // A link is a few hundred bytes.
  static final int MAX_CREATE_BODY = 4 << 10;
  static final Duration HEARTBEAT = Duration.ofSeconds(15);

  private final App app;
  private final ObjectMapper json = new ObjectMapper();

  public ReviewController(App app) {
    this.app = app;
  }

  record CreateBody(String prUrl) {}

  @PostMapping("/api/reviews")
  public ResponseEntity<Object> create(HttpServletRequest request) {
    App.checkLimit(app.createLimit, request, "Too many reviews started. Please wait a moment and try again.");
    CreateBody body = JsonBody.read(request, MAX_CREATE_BODY, CreateBody.class);

    User user = app.user(request);
    Review rv = app.reviews.create(body.prUrl() == null ? "" : body.prUrl(), app.githubToken(user), App.viewerId(user));
    app.rememberRepo(user, rv.pullRequest.owner + "/" + rv.pullRequest.repo);
    return ResponseEntity.status(202).body(Dtos.summary(rv));
  }

  @GetMapping("/api/reviews")
  public Map<String, Object> list(@RequestParam(required = false) String limit, HttpServletRequest request) {
    int n = 0;
    if (limit != null && !limit.isEmpty()) {
      try {
        n = Integer.parseInt(limit);
      } catch (NumberFormatException e) {
        throw new ApiException(400, "invalid_request", "limit must be a whole number.");
      }
    }
    List<Object> out = new ArrayList<>();
    for (Review rv : app.reviews.list(n, App.viewerId(app.user(request)))) {
      out.add(Dtos.summary(rv));
    }
    return Map.of("reviews", out);
  }

  @GetMapping("/api/reviews/{id}")
  public Map<String, Object> get(@PathVariable String id, HttpServletRequest request) {
    return Dtos.review(app.reviews.get(id, App.viewerId(app.user(request))));
  }

  @GetMapping("/api/reviews/{id}/findings/{findingId}")
  public Map<String, Object> finding(@PathVariable String id, @PathVariable String findingId, HttpServletRequest request) {
    return Dtos.findingDetail(app.reviews.getFinding(id, findingId, App.viewerId(app.user(request))));
  }

  // Server-sent events: the current status, then each change, until the review finishes.
  @GetMapping("/api/reviews/{id}/events")
  public void events(@PathVariable String id, HttpServletRequest request, HttpServletResponse response)
      throws IOException, InterruptedException {
    // A missing review is still a normal JSON error: nothing has been streamed yet.
    ReviewService.Stream stream = app.reviews.watch(id, App.viewerId(app.user(request)));
    try {
      response.setStatus(200);
      response.setContentType("text/event-stream");
      response.setHeader("Cache-Control", "no-cache");
      response.setHeader("X-Accel-Buffering", "no");
      OutputStream out = response.getOutputStream();

      send(out, response, stream.current());
      if (stream.current().status().isTerminal()) {
        return;
      }
      Status last = stream.current().status();
      long lastWrite = System.nanoTime();

      while (!app.closing.get()) {
        Event event = stream.events().next(Duration.ofSeconds(1));
        if (event == null) {
          if (stream.events().isClosed()) {
            return; // this subscriber fell behind; reconnecting resumes cleanly
          }
          if (System.nanoTime() - lastWrite >= HEARTBEAT.toNanos()) {
            // A comment line: ignored by EventSource, but keeps the connection warm.
            write(out, response, ": keepalive\n\n");
            lastWrite = System.nanoTime();
          }
          continue;
        }
        if (event.status() == last) {
          continue; // subscribing before reading can report a status twice
        }
        last = event.status();
        send(out, response, event);
        lastWrite = System.nanoTime();
        if (event.status().isTerminal()) {
          return;
        }
      }
    } catch (IOException e) {
      // The client went away.
    } finally {
      stream.close().run();
    }
  }

  private void send(OutputStream out, HttpServletResponse response, Event event) throws IOException {
    write(out, response, "event: status\ndata: " + json.writeValueAsString(Dtos.event(event)) + "\n\n");
  }

  private static void write(OutputStream out, HttpServletResponse response, String text) throws IOException {
    out.write(text.getBytes(StandardCharsets.UTF_8));
    response.flushBuffer();
  }
}
