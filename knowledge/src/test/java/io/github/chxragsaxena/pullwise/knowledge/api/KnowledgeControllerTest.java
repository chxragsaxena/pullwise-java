package io.github.chxragsaxena.pullwise.knowledge.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.chxragsaxena.pullwise.knowledge.auth.TokenVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@SpringBootTest(properties = {
    "DATABASE_URL=postgres://unused@localhost/unused",
    "COHERE_API_KEY=unused",
    "JWT_SECRET=" + KnowledgeControllerTest.SECRET})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(Fakes.class)
class KnowledgeControllerTest {

  static final String SECRET = "0123456789abcdef0123456789abcdef";

  static final String INDEX_BODY = """
      {"repo":"o/r","ref":"abc123","files":[
        {"path":"a.go","content":"package a\\nfunc A() {}\\n"},
        {"path":"b.py","content":"def b():\\n    pass\\n"}]}""";

  @Autowired MockMvc mvc;
  @Autowired Fakes.FakeStore store;
  @Autowired Fakes.FakeEmbedder embedder;
  final ObjectMapper json = new ObjectMapper();

  @BeforeEach
  void reset() {
    store.reset();
    embedder.calls = 0;
    embedder.fail = false;
  }

  static String token(String tenant, String... scopes) {
    return TokenVerifier.issue(SECRET, "pullwise", "pullwise-knowledge", tenant, List.of(scopes),
        Duration.ofMinutes(1), Instant.now());
  }

  MockHttpServletResponse call(String method, String path, String body, String token) throws Exception {
    MockHttpServletRequestBuilder req = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path)
        .contentType("application/json")
        .content(body == null ? "" : body);
    if (token != null) {
      req.header("Authorization", "Bearer " + token);
    }
    return mvc.perform(req).andReturn().getResponse();
  }

  String errorCode(MockHttpServletResponse res) throws Exception {
    return json.readTree(res.getContentAsString()).path("error").path("code").asText();
  }

  JsonNode body(MockHttpServletResponse res) throws Exception {
    return json.readTree(res.getContentAsString());
  }

  @Test
  void routesNeedTheRightToken() throws Exception {
    String[][] routes = {
        {"POST", "/v1/index", INDEX_BODY, "index"},
        {"POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"x\"}", "search"},
        {"DELETE", "/v1/repos/o/r", "", "index"},
        {"GET", "/v1/repos/o/r", "", "search"},
    };
    for (String[] r : routes) {
      MockHttpServletResponse noToken = call(r[0], r[1], r[2], null);
      assertEquals(401, noToken.getStatus(), r[1] + " without a token");
      assertEquals("unauthorized", errorCode(noToken));
      assertEquals("Bearer", noToken.getHeader("WWW-Authenticate"));

      String otherScope = r[3].equals("index") ? "search" : "index";
      MockHttpServletResponse wrongScope = call(r[0], r[1], r[2], token("u1", otherScope));
      assertEquals(403, wrongScope.getStatus(), r[1] + " with the wrong scope");
      assertEquals("forbidden", errorCode(wrongScope));
    }
    MockHttpServletResponse badToken = call("GET", "/v1/repos/o/r", "", "nope");
    assertEquals(401, badToken.getStatus());
    assertEquals("Bearer error=\"invalid_token\"", badToken.getHeader("WWW-Authenticate"));
  }

  @Test
  void filesMayArriveAsBase64() throws Exception {
    String enc = Base64.getEncoder().encodeToString("# Title\n\nRun `rm -rf build` then <script>.\n".getBytes(StandardCharsets.UTF_8));
    String body = "{\"repo\":\"o/r\",\"ref\":\"abc\",\"files\":[{\"path\":\"README.md\",\"contentBase64\":\"" + enc + "\"}]}";
    MockHttpServletResponse res = call("POST", "/v1/index", body, token("u1", "index"));
    assertEquals(200, res.getStatus(), res.getContentAsString());
    assertTrue(store.repos.get("u1|o/r").get(0).chunk().content().contains("rm -rf build"));

    // A new ref each time, so the "already indexed" shortcut does not skip the checks.
    String notBase64 = "{\"repo\":\"o/r\",\"ref\":\"def\",\"files\":[{\"path\":\"a.md\",\"contentBase64\":\"%%%\"}]}";
    assertEquals(400, call("POST", "/v1/index", notBase64, token("u1", "index")).getStatus());
    String both = "{\"repo\":\"o/r\",\"ref\":\"ghi\",\"files\":[{\"path\":\"a.md\",\"content\":\"x\",\"contentBase64\":\"" + enc + "\"}]}";
    assertEquals(400, call("POST", "/v1/index", both, token("u1", "index")).getStatus());
  }

  @Test
  void healthIsOpenAndReadinessHidesTheReason() throws Exception {
    assertEquals(200, call("GET", "/healthz", "", null).getStatus());
    assertEquals(200, call("GET", "/readyz", "", null).getStatus());
    store.reachable = false;
    MockHttpServletResponse res = call("GET", "/readyz", "", null);
    assertEquals(503, res.getStatus());
    assertEquals("not_ready", errorCode(res));
  }

  @Test
  void indexThenSearchUsesTheTokensTenant() throws Exception {
    MockHttpServletResponse res = call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    assertEquals(200, res.getStatus(), res.getContentAsString());
    assertEquals("indexed", body(res).path("status").asText());
    assertEquals(2, body(res).path("files").asInt());

    // Another tenant sees nothing.
    res = call("POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"retry\"}", token("u2", "search"));
    assertEquals(0, body(res).path("results").size());

    res = call("POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"retry\",\"topK\":1}", token("u1", "search"));
    assertEquals(200, res.getStatus());
    JsonNode results = body(res).path("results");
    assertEquals(1, results.size());
    assertEquals("a.go", results.get(0).path("path").asText());
    assertTrue(results.get(0).has("startLine"));
    assertTrue(results.get(0).has("score"));
  }

  @Test
  void aTenantInTheBodyIsRefusedNotIgnored() throws Exception {
    String body = "{\"repo\":\"o/r\",\"query\":\"x\",\"tenant\":\"someone-else\"}";
    MockHttpServletResponse res = call("POST", "/v1/search", body, token("u1", "search"));
    assertEquals(400, res.getStatus());
    assertFalse(store.tenantsSeen.contains("someone-else"));
  }

  @Test
  void indexIsSkippedWhenTheRefIsAlreadyIndexed() throws Exception {
    call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    MockHttpServletResponse res = call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    assertEquals("unchanged", body(res).path("status").asText());
    assertEquals(1, embedder.calls);
  }

  @Test
  void indexValidation() throws Exception {
    String big = "x".repeat(200_001);
    Object[][] cases = {
        {"nope", 400, "invalid_request"},
        {"{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[{\"path\":\"a\",\"content\":\"x\"}]}{}", 400, "invalid_request"},
        {"{\"repo\":\"nope\",\"ref\":\"a\",\"files\":[{\"path\":\"a\",\"content\":\"x\"}]}", 400, "invalid_request"},
        {"{\"repo\":\"../x/y\",\"ref\":\"a\",\"files\":[{\"path\":\"a\",\"content\":\"x\"}]}", 400, "invalid_request"},
        {"{\"repo\":\"o/r\",\"ref\":\"has space\",\"files\":[{\"path\":\"a\",\"content\":\"x\"}]}", 400, "invalid_request"},
        {"{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[]}", 400, "invalid_request"},
        {"{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[{\"path\":\"\",\"content\":\"x\"}]}", 400, "invalid_request"},
        {"{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[{\"path\":\"a.go\",\"content\":\"" + big + "\"}]}", 413, "too_large"},
    };
    for (Object[] tc : cases) {
      MockHttpServletResponse res = call("POST", "/v1/index", (String) tc[0], token("u1", "index"));
      assertEquals(tc[1], res.getStatus(), res.getContentAsString());
      assertEquals(tc[2], errorCode(res));
    }
  }

  @Test
  void tooManyChunksAndTooLargeABodyAreRefused() throws Exception {
    List<String> files = new ArrayList<>();
    for (int i = 0; i < 1000; i++) {
      // Each file has 4 short blocks far apart, so it makes several chunks.
      files.add("{\"path\":\"f" + i + ".py\",\"content\":\"" + ("a = 1\\n" + "#".repeat(1600) + "\\n").repeat(4) + "\"}");
    }
    String body = "{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[" + String.join(",", files) + "]}";
    MockHttpServletResponse res = call("POST", "/v1/index", body, token("u1", "index"));
    assertEquals(413, res.getStatus(), res.getContentAsString());
    assertEquals(0, embedder.calls);

    String huge = "{\"repo\":\"o/r\",\"ref\":\"a\",\"files\":[{\"path\":\"a\",\"content\":\"" + "y".repeat(KnowledgeController.MAX_INDEX_BODY) + "\"}]}";
    res = call("POST", "/v1/index", huge, token("u1", "index"));
    assertEquals(413, res.getStatus());
    assertEquals("too_large", errorCode(res));
  }

  @Test
  void searchValidation() throws Exception {
    String[] cases = {
        "{\"repo\":\"x\",\"query\":\"q\"}",
        "{\"repo\":\"o/r\",\"query\":\"\"}",
        "{\"repo\":\"o/r\",\"query\":\"" + "q".repeat(4001) + "\"}",
        "{\"repo\":\"o/r\",\"query\":\"q\",\"topK\":500}",
        "{\"repo\":\"o/r\",\"query\":\"q\",\"topK\":-1}",
        "{\"repo\":\"o/r\",\"query\":\"q\",\"keywords\":\"" + "k".repeat(4001) + "\"}",
    };
    for (String body : cases) {
      MockHttpServletResponse res = call("POST", "/v1/search", body, token("u1", "search"));
      assertEquals(400, res.getStatus(), body);
      assertEquals("invalid_request", errorCode(res));
    }
  }

  @Test
  void keywordsDefaultToTheQueryUnlessGivenOrEmpty() throws Exception {
    String t = token("u1", "search");
    call("POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"which model\"}", t);
    call("POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"which model\",\"keywords\":\"cohere embed\"}", t);
    call("POST", "/v1/search", "{\"repo\":\"o/r\",\"query\":\"which model\",\"keywords\":\"\"}", t);
    assertEquals(List.of("which model", "cohere embed", ""), store.keywordsSeen);
  }

  @Test
  void searchCanExcludePaths() throws Exception {
    call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    MockHttpServletResponse res = call("POST", "/v1/search",
        "{\"repo\":\"o/r\",\"query\":\"q\",\"excludePaths\":[\"a.go\"]}", token("u1", "search"));
    JsonNode results = body(res).path("results");
    assertEquals(1, results.size());
    assertEquals("b.py", results.get(0).path("path").asText());
  }

  @Test
  void failuresAreReportedWithoutLeakingDetails() throws Exception {
    embedder.fail = true;
    MockHttpServletResponse res = call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    assertEquals(502, res.getStatus());
    assertEquals("embedding_unavailable", errorCode(res));
    assertFalse(res.getContentAsString().contains("10.0.0.7"));

    embedder.fail = false;
    store.failReplace = true;
    res = call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    assertEquals(500, res.getStatus());
    assertEquals("internal_error", errorCode(res));
    assertFalse(res.getContentAsString().contains("disk full"));
  }

  @Test
  void repoStatusReportsTheIndexedRefPerTenant() throws Exception {
    call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    MockHttpServletResponse res = call("GET", "/v1/repos/o/r", "", token("u1", "search"));
    assertEquals(200, res.getStatus());
    assertEquals("abc123", body(res).path("ref").asText());
    assertEquals(404, call("GET", "/v1/repos/o/r", "", token("u2", "search")).getStatus());
  }

  @Test
  void deleteRepo() throws Exception {
    call("POST", "/v1/index", INDEX_BODY, token("u1", "index"));
    assertEquals(404, call("DELETE", "/v1/repos/o/r", "", token("u2", "index")).getStatus());
    assertEquals(204, call("DELETE", "/v1/repos/o/r", "", token("u1", "index")).getStatus());
    assertEquals(404, call("DELETE", "/v1/repos/o/r", "", token("u1", "index")).getStatus());
  }

  @Test
  void requestIdIsKeptWhenWellFormedAndReplacedWhenNot() throws Exception {
    MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders.get("/healthz").header("X-Request-ID", "trace-123"))
        .andReturn().getResponse();
    assertEquals("trace-123", res.getHeader("X-Request-ID"));

    res = mvc.perform(MockMvcRequestBuilders.get("/healthz").header("X-Request-ID", "bad id with spaces"))
        .andReturn().getResponse();
    assertNotEquals("bad id with spaces", res.getHeader("X-Request-ID"));
    assertEquals(16, res.getHeader("X-Request-ID").length());
    assertEquals("no-store", res.getHeader("Cache-Control"));
  }

  @Test
  void unknownRoutesAre404InTheStandardShape() throws Exception {
    MockHttpServletResponse res = call("GET", "/nope", "", null);
    assertEquals(404, res.getStatus());
    assertEquals("not_found", errorCode(res));
    assertEquals(404, call("POST", "/healthz", "", null).getStatus());
  }
}
