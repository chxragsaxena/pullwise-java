package io.github.chxragsaxena.pullwise.backend.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.SecretKey;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

// Calls the separate knowledge service (repo indexing and search) with short-lived signed tokens.
public class KnowledgeClient {

  static final Duration TOKEN_TTL = Duration.ofMinutes(1);
  // A large repo may be paced by the embedding provider's rate limit.
  static final Duration INDEX_TIMEOUT = Duration.ofMinutes(6);
  static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(20);

  // One source file to index.
  public record SourceFile(String path, String content) {}

  // A piece of related code the service found.
  public record Snippet(String path, int startLine, int endLine, String content, double score) {}

  public record IndexResult(String status, int files, int chunks) {}

  // An error answer from the service.
  public static class KnowledgeException extends RuntimeException {
    public final int status;

    public KnowledgeException(int status, String code, String message) {
      super("knowledge service: " + status + " " + code + ": " + message);
      this.status = status;
    }
  }

  private final String baseUrl;
  private final SecretKey key;
  private final String issuer;
  private final String audience;
  private final HttpClient http;
  private final ObjectMapper json = new ObjectMapper();

  // sslContext is null for plain HTTP, or built by Tls.clientContext for (mutual) TLS.
  public KnowledgeClient(String baseUrl, String secret, String issuer, String audience, SSLContext sslContext) {
    URI uri = URI.create(baseUrl);
    if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()) || uri.getHost() == null) {
      throw new IllegalArgumentException("knowledge URL " + baseUrl + " is not a valid http(s) URL");
    }
    if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
      throw new IllegalArgumentException("knowledge JWT secret must be at least 32 bytes");
    }
    this.baseUrl = baseUrl.replaceAll("/+$", "");
    this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    this.issuer = issuer;
    this.audience = audience;
    HttpClient.Builder builder = HttpClient.newBuilder();
    if (sslContext != null) {
      SSLParameters params = new SSLParameters();
      params.setProtocols(new String[] {"TLSv1.3"});
      builder.sslContext(sslContext).sslParameters(params);
    }
    this.http = builder.build();
  }

  // Whose index a call may touch: a signed-in user's own, or the shared one for anonymous callers.
  public static String tenant(String viewerId) {
    return (viewerId == null || viewerId.isEmpty()) ? "public" : "u" + viewerId;
  }

  // Replaces the tenant's index of a repository with these files at ref.
  public IndexResult index(String tenant, String repo, String ref, List<SourceFile> files, String requestId) throws Exception {
    // Base64, because web firewalls in front of the service mistake plain source code for attacks.
    List<Map<String, String>> wireFiles = new ArrayList<>();
    for (SourceFile f : files) {
      wireFiles.add(Map.of("path", f.path(),
          "contentBase64", Base64.getEncoder().encodeToString(f.content().getBytes(StandardCharsets.UTF_8))));
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("repo", repo);
    body.put("ref", ref);
    body.put("files", wireFiles);
    JsonNode out = call("POST", "/v1/index", tenant, List.of("index"), body, INDEX_TIMEOUT, requestId);
    return new IndexResult(out.path("status").asText(), out.path("files").asInt(), out.path("chunks").asInt());
  }

  // The chunks closest to query; the service also uses the query's words for keyword search.
  public List<Snippet> search(String tenant, String repo, String query, int topK, List<String> excludePaths,
      String requestId) throws Exception {
    return searchHybrid(tenant, repo, query, null, topK, excludePaths, requestId);
  }

  // Like search, with separate words for the keyword half; "" means vectors only, null means use the query.
  public List<Snippet> searchHybrid(String tenant, String repo, String query, String keywords, int topK,
      List<String> excludePaths, String requestId) throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("repo", repo);
    body.put("query", query);
    if (keywords != null) {
      body.put("keywords", keywords);
    }
    body.put("topK", topK);
    body.put("excludePaths", excludePaths);
    JsonNode out = call("POST", "/v1/search", tenant, List.of("search"), body, SEARCH_TIMEOUT, requestId);

    List<Snippet> snippets = new ArrayList<>();
    for (JsonNode r : out.path("results")) {
      snippets.add(new Snippet(r.path("path").asText(), r.path("startLine").asInt(), r.path("endLine").asInt(),
          r.path("content").asText(), r.path("score").asDouble()));
    }
    return snippets;
  }

  // The commit indexed for this repo, or null if it is not indexed.
  public String indexedRef(String tenant, String repo, String requestId) throws Exception {
    String[] ownerAndName = repo.split("/", 2);
    if (ownerAndName.length != 2) {
      throw new IllegalArgumentException("repo " + repo + " must look like owner/name");
    }
    String path = "/v1/repos/" + escape(ownerAndName[0]) + "/" + escape(ownerAndName[1]);
    try {
      return call("GET", path, tenant, List.of("search"), null, SEARCH_TIMEOUT, requestId).path("ref").asText();
    } catch (KnowledgeException e) {
      if (e.status == 404) {
        return null;
      }
      throw e;
    }
  }

  private JsonNode call(String method, String path, String tenant, List<String> scopes, Object body,
      Duration timeout, String requestId) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
        .timeout(timeout)
        .header("Authorization", "Bearer " + token(tenant, scopes));
    if (requestId != null && !requestId.isEmpty()) {
      request.header("X-Request-ID", requestId);
    }
    if (body != null) {
      request.header("Content-Type", "application/json")
          .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
    } else {
      request.method(method, HttpRequest.BodyPublishers.noBody());
    }

    HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() < 200 || response.statusCode() > 299) {
      JsonNode error = readOrEmpty(response.body()).path("error");
      throw new KnowledgeException(response.statusCode(), error.path("code").asText(""), error.path("message").asText(""));
    }
    return json.readTree(response.body());
  }

  // A one-minute HS256 token naming the tenant and what the call may do.
  private String token(String tenant, List<String> scopes) {
    if (tenant == null || tenant.isEmpty()) {
      throw new IllegalArgumentException("a tenant is required");
    }
    Instant now = Instant.now();
    return Jwts.builder()
        .issuer(issuer)
        .audience().add(audience).and()
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(TOKEN_TTL)))
        .claim("tenant", tenant)
        .claim("scopes", scopes)
        .signWith(key, Jwts.SIG.HS256)
        .compact();
  }

  private JsonNode readOrEmpty(String text) {
    try {
      return json.readTree(text);
    } catch (Exception e) {
      return json.createObjectNode();
    }
  }

  private static String escape(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }
}
