package io.github.chxragsaxena.pullwise.knowledge.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CohereEmbedderTest {

  final ObjectMapper json = new ObjectMapper();
  final List<JsonNode> requests = new ArrayList<>();
  final AtomicInteger hits = new AtomicInteger();
  final List<Duration> waits = new ArrayList<>();
  HttpServer server;

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  // A fake Cohere: the first `failures` calls get `status`, then it answers with dim-sized vectors.
  CohereEmbedder fakeCohere(int dim, int failures, int status, String retryAfter) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v2/embed", exchange -> {
      JsonNode req = json.readTree(exchange.getRequestBody());
      requests.add(req);
      byte[] body;
      int code;
      if (hits.incrementAndGet() <= failures) {
        code = status;
        body = "{\"message\":\"upstream trouble\"}".getBytes(StandardCharsets.UTF_8);
        if (retryAfter != null) {
          exchange.getResponseHeaders().add("Retry-After", retryAfter);
        }
      } else {
        List<float[]> vectors = new ArrayList<>();
        for (int i = 0; i < req.path("texts").size(); i++) {
          vectors.add(new float[dim]);
        }
        code = 200;
        body = json.writeValueAsBytes(Map.of("embeddings", Map.of("float", vectors)));
      }
      exchange.sendResponseHeaders(code, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
    server.start();

    // Records the waits instead of really sleeping.
    return new CohereEmbedder("test-key", "http://127.0.0.1:" + server.getAddress().getPort()) {
      @Override
      protected void sleep(Duration wait) {
        waits.add(wait);
      }
    };
  }

  static List<String> texts(int n) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      out.add("t" + i);
    }
    return out;
  }

  @Test
  void batchesAtTheLimitAndAsksForTheStoredDimension() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 0, 200, null);
    List<float[]> got = e.embed(texts(200), Embedder.Kind.DOCUMENT);
    assertEquals(200, got.size());
    assertEquals(3, requests.size());
    assertEquals(96, requests.get(0).path("texts").size());
    assertEquals(8, requests.get(2).path("texts").size());
    assertEquals(Embedder.DIMENSION, requests.get(0).path("output_dimension").asInt());
  }

  @Test
  void documentsAndQueriesUseDifferentModels() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 0, 200, null);
    e.embed(texts(1), Embedder.Kind.DOCUMENT);
    e.embed(texts(1), Embedder.Kind.QUERY);
    assertEquals(CohereEmbedder.DOCUMENT_MODEL, requests.get(0).path("model").asText());
    assertEquals("search_document", requests.get(0).path("input_type").asText());
    assertEquals(CohereEmbedder.QUERY_MODEL, requests.get(1).path("model").asText());
    assertEquals("search_query", requests.get(1).path("input_type").asText());
  }

  @Test
  void aVectorOfTheWrongSizeIsRejected() throws Exception {
    CohereEmbedder e = fakeCohere(10, 0, 200, null);
    assertThrows(Exception.class, () -> e.embed(texts(1), Embedder.Kind.DOCUMENT));
  }

  @Test
  void aRateLimitedBatchWaitsAndRetries() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 2, 429, null);
    assertEquals(1, e.embed(texts(1), Embedder.Kind.DOCUMENT).size());
    assertEquals(3, hits.get());
    assertEquals(List.of(CohereEmbedder.DEFAULT_RATE_LIMIT_WAIT, CohereEmbedder.DEFAULT_RATE_LIMIT_WAIT), waits);
  }

  @Test
  void theWaitCohereAsksForIsUsed() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 1, 429, "12");
    e.embed(texts(1), Embedder.Kind.DOCUMENT);
    assertEquals(List.of(Duration.ofSeconds(12)), waits);
  }

  @Test
  void theWaitCohereAsksForIsCapped() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 1, 429, "3600");
    e.embed(texts(1), Embedder.Kind.DOCUMENT);
    assertEquals(List.of(CohereEmbedder.MAX_RATE_LIMIT_WAIT), waits);
  }

  @Test
  void itGivesUpAfterTheRetries() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 100, 429, null);
    CohereApiException err = assertThrows(CohereApiException.class, () -> e.embed(texts(1), Embedder.Kind.DOCUMENT));
    assertEquals(429, err.status);
    assertEquals(CohereEmbedder.MAX_RATE_LIMIT_RETRIES + 1, hits.get());
  }

  @Test
  void otherErrorsAreNotRetried() throws Exception {
    CohereEmbedder e = fakeCohere(Embedder.DIMENSION, 100, 500, null);
    CohereApiException err = assertThrows(CohereApiException.class, () -> e.embed(texts(3), Embedder.Kind.DOCUMENT));
    assertEquals(500, err.status);
    assertEquals("upstream trouble", err.apiMessage);
    assertTrue(waits.isEmpty());
  }
}
