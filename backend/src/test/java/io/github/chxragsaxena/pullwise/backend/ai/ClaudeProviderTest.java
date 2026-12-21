package io.github.chxragsaxena.pullwise.backend.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ClaudeProviderTest {

  HttpServer server;
  // Each request takes the next canned reply: status code and body.
  final List<Object[]> replies = new ArrayList<>();
  final List<String> bodies = new ArrayList<>();
  final List<String> betaHeaders = new ArrayList<>();

  ClaudeProvider start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/messages", exchange -> {
      bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      betaHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("anthropic-beta")));
      Object[] reply = replies.remove(0);
      byte[] out = ((String) reply[1]).getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("content-type", "application/json");
      exchange.sendResponseHeaders((int) reply[0], out.length);
      exchange.getResponseBody().write(out);
      exchange.close();
    });
    server.start();
    return new ClaudeProvider("key", "system", ClaudeProvider.DEFAULT_MODEL,
        "http://127.0.0.1:" + server.getAddress().getPort());
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  // A Messages API response with one thinking block and one text block.
  static String message(String text, String stopReason, String stopDetails) {
    String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"");
    return "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-5\","
        + "\"content\":[{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"sig\"},"
        + "{\"type\":\"text\",\"text\":\"" + escaped + "\"}],"
        + "\"stop_reason\":\"" + stopReason + "\",\"stop_sequence\":null,\"stop_details\":" + stopDetails + ","
        + "\"usage\":{\"input_tokens\":10,\"output_tokens\":20}}";
  }

  static String findings(double confidence) {
    return "{\"findings\":[{\"checkId\":\"naming\",\"file\":\"a.go\",\"line\":3,\"endLine\":0,"
        + "\"evidence\":\"e\",\"found\":\"f\",\"why\":\"w\",\"improvement\":\"i\",\"confidence\":" + confidence + "}]}";
  }

  ReviewInput input() {
    return new ReviewInput(PromptsTest.skill(), PromptsTest.skill().checks(), List.of(), List.of());
  }

  @Test
  void reviewSendsTheSchemaAndReadsFindings() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message(findings(0.8), "end_turn", "null")});

    List<AiFinding> got = claude.review(input());

    assertEquals(1, got.size());
    assertEquals(3, got.get(0).line());
    String body = bodies.get(0);
    assertTrue(body.contains("\"model\":\"claude-opus-5-5\""), body);
    assertTrue(body.contains("\"json_schema\""), body);
    assertTrue(body.contains("\"additionalProperties\":false"), body);
    assertTrue(body.contains("\"effort\":\"high\""), body);
    assertTrue(body.contains("\"fallbacks\":\"default\""), body);
    assertTrue(betaHeaders.get(0).contains("server-side-fallback-2026-07-01"));
  }

  @Test
  void noChecksMeansNoRequest() throws Exception {
    ClaudeProvider claude = start();
    ReviewInput empty = new ReviewInput(PromptsTest.skill(), List.of(), List.of(), List.of());
    assertTrue(claude.review(empty).isEmpty());
    assertTrue(bodies.isEmpty());
  }

  @Test
  void emptyFindingsIsNotAnError() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message("{\"findings\":[]}", "end_turn", "null")});
    assertTrue(claude.review(input()).isEmpty());
  }

  @Test
  void confidenceIsClamped() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message(findings(7), "end_turn", "null")});
    assertEquals(1.0, claude.review(input()).get(0).confidence());
  }

  @Test
  void apiErrorNamesTheSkill() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {400, "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"bad\"}}"});
    AiException e = assertThrows(AiException.class, () -> claude.review(input()));
    assertTrue(e.getMessage().contains("skill " + PromptsTest.skill().id()), e.getMessage());
    assertTrue(e.getMessage().contains("status 400"), e.getMessage());
  }

  @Test
  void maxTokensIsAnError() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message("{", "max_tokens", "null")});
    AiException e = assertThrows(AiException.class, () -> claude.review(input()));
    assertTrue(e.getMessage().contains("max_tokens"));
  }

  @Test
  void refusalIsAnError() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message("", "refusal", "{\"type\":\"refusal\",\"category\":\"cyber\",\"explanation\":null}")});
    AiException e = assertThrows(AiException.class, () -> claude.review(input()));
    assertTrue(e.getMessage().contains("declined"), e.getMessage());
    assertTrue(e.getMessage().contains("cyber"), e.getMessage());
  }

  @Test
  void unparsableAnswerIsAnError() throws Exception {
    ClaudeProvider claude = start();
    replies.add(new Object[] {200, message("not json", "end_turn", "null")});
    AiException e = assertThrows(AiException.class, () -> claude.review(input()));
    assertTrue(e.getMessage().contains("parse"));
  }
}
