package io.github.chxragsaxena.pullwise.backend.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GroqProviderTest {

  HttpServer server;
  // Each request takes the next canned reply: status code and body.
  final List<Object[]> replies = new ArrayList<>();
  final List<String> bodies = new ArrayList<>();

  GroqProvider start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/chat/completions", exchange -> {
      bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      Object[] reply = replies.remove(0);
      byte[] out = ((String) reply[1]).getBytes(StandardCharsets.UTF_8);
      if ((int) reply[0] == 429) {
        exchange.getResponseHeaders().add("Retry-After", "1");
      }
      exchange.sendResponseHeaders((int) reply[0], out.length);
      exchange.getResponseBody().write(out);
      exchange.close();
    });
    server.start();
    String base = "http://127.0.0.1:" + server.getAddress().getPort();
    // No real waiting in tests.
    return new GroqProvider("key", "system", "model", base) {
      @Override
      protected void pause(Duration wait) {
      }
    };
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  static String choice(String content, String finish) {
    String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"");
    return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + escaped + "\"},\"finish_reason\":\"" + finish + "\"}]}";
  }

  ReviewInput input() {
    return new ReviewInput(PromptsTest.skill(), PromptsTest.skill().checks(), List.of(), List.of());
  }

  @Test
  void reviewSendsTheSchemaAndReadsFindings() throws Exception {
    GroqProvider groq = start();
    replies.add(new Object[] {200, choice("{\"findings\":[{\"checkId\":\"naming\",\"file\":\"a.go\",\"line\":3,\"endLine\":0,"
        + "\"evidence\":\"e\",\"found\":\"f\",\"why\":\"w\",\"improvement\":\"i\",\"confidence\":0.8}]}", "stop")});

    List<AiFinding> got = groq.review(input());

    assertEquals(1, got.size());
    assertEquals(3, got.get(0).line());
    assertTrue(bodies.get(0).contains("\"response_format\""));
    assertTrue(bodies.get(0).contains("\"report_findings\""));
    assertTrue(bodies.get(0).contains("\"max_tokens\":8000"));
  }

  @Test
  void cutOffReviewIsAnError() throws Exception {
    GroqProvider groq = start();
    replies.add(new Object[] {200, choice("{", "length")});
    AiException e = assertThrows(AiException.class, () -> groq.review(input()));
    assertTrue(e.getMessage().contains("cut off"));
  }

  @Test
  void rateLimitIsRetried() throws Exception {
    GroqProvider groq = start();
    replies.add(new Object[] {429, "{\"error\":{\"type\":\"rate_limit\",\"message\":\"slow down\"}}"});
    replies.add(new Object[] {200, choice("hello", "stop")});

    assertEquals("hello", groq.chat("system", List.of(new ChatMessage("user", "hi"))));
    assertEquals(2, bodies.size());
  }

  @Test
  void otherErrorsAreNotRetried() throws Exception {
    GroqProvider groq = start();
    replies.add(new Object[] {401, "{\"error\":{\"type\":\"auth\",\"message\":\"bad key\"}}"});
    GroqApiException e = assertThrows(GroqApiException.class, () -> groq.chat("s", List.of()));
    assertEquals(401, e.status);
  }

  @Test
  void chatAcceptsACutOffAnswerButNotAnEmptyOne() throws Exception {
    GroqProvider groq = start();
    replies.add(new Object[] {200, choice("partial", "length")});
    replies.add(new Object[] {200, choice("   ", "stop")});
    assertEquals("partial", groq.chat("s", List.of()));
    assertThrows(AiException.class, () -> groq.chat("s", List.of()));
  }

  @Test
  void retryDelayReadsHeaderThenMessage() {
    assertEquals(Duration.ofMillis(2250), GroqProvider.retryDelay("2", ""));
    assertEquals(Duration.ofMillis(1750), GroqProvider.retryDelay("", "Please try again in 1.5s."));
    assertEquals(Duration.ofSeconds(5), GroqProvider.retryDelay("", "no hint"));
  }
}
