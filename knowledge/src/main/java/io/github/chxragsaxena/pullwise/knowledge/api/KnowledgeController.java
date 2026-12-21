package io.github.chxragsaxena.pullwise.knowledge.api;

import io.github.chxragsaxena.pullwise.knowledge.auth.AuthInterceptor;
import io.github.chxragsaxena.pullwise.knowledge.auth.Claims;
import io.github.chxragsaxena.pullwise.knowledge.auth.RequireScope;
import io.github.chxragsaxena.pullwise.knowledge.chunk.Chunk;
import io.github.chxragsaxena.pullwise.knowledge.chunk.Chunker;
import io.github.chxragsaxena.pullwise.knowledge.embed.Embedder;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore.Match;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore.Stored;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// The knowledge API. The tenant always comes from the token, never from the request.
@RestController
public class KnowledgeController {

  private static final Logger log = LoggerFactory.getLogger(KnowledgeController.class);

  // Limits that protect the service from oversized or abusive requests.
  static final int MAX_INDEX_BODY = 16 << 20;
  static final int MAX_SEARCH_BODY = 64 << 10;
  static final int MAX_FILES = 1000;
  static final int MAX_FILE_BYTES = 200_000;
  static final int MAX_CHUNKS = 3000;
  static final int MAX_PATH_LENGTH = 500;
  static final int MAX_QUERY_CHARS = 4000;
  static final int DEFAULT_TOP_K = 5;
  static final int MAX_TOP_K = 20;
  static final int MAX_EXCLUDE = 100;

  static final String REPO_PATTERN = "[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}";
  static final String REF_PATTERN = "[A-Za-z0-9._/-]{1,100}";

  // A file arrives as plain "content" or as "contentBase64" (for callers behind a web firewall).
  record FileInput(String path, String content, String contentBase64) {}

  record IndexRequest(String repo, String ref, List<FileInput> files) {}

  // keywords: left out means use the query's words; "" means vector search only.
  record SearchRequest(String repo, String query, String keywords, Integer topK, List<String> excludePaths) {}

  private final KnowledgeStore store;
  private final Embedder embedder;

  public KnowledgeController(KnowledgeStore store, Embedder embedder) {
    this.store = store;
    this.embedder = embedder;
  }

  @GetMapping("/healthz")
  public Map<String, String> health() {
    return Map.of("status", "ok");
  }

  // Ready only when the database answers. The reason is not exposed.
  @GetMapping("/readyz")
  public ResponseEntity<Object> ready() {
    if (!store.isReachable()) {
      log.warn("not ready: the database is unreachable");
      return ApiErrors.error(503, "not_ready", "The service is not ready.");
    }
    return ResponseEntity.ok(Map.of("status", "ready"));
  }

  @PostMapping("/v1/index")
  @RequireScope(Claims.INDEX)
  public Map<String, Object> index(HttpServletRequest request) throws Exception {
    Claims claims = AuthInterceptor.claimsOf(request);
    IndexRequest req = JsonBody.read(request, MAX_INDEX_BODY, IndexRequest.class);

    if (req.repo() == null || !req.repo().matches(REPO_PATTERN)) {
      throw badRequest("\"repo\" must look like owner/name.");
    }
    if (req.ref() == null || !req.ref().matches(REF_PATTERN)) {
      throw badRequest("\"ref\" must be a commit or branch name.");
    }
    if (req.files() == null || req.files().isEmpty() || req.files().size() > MAX_FILES) {
      throw badRequest("\"files\" must hold between 1 and " + MAX_FILES + " files.");
    }

    // Already indexed at this commit: nothing to do, and no embedding calls spent.
    String indexedRef = store.indexedRef(claims.tenant(), req.repo());
    if (req.ref().equals(indexedRef)) {
      return indexResponse(req.repo(), req.ref(), "unchanged", 0, 0);
    }

    List<Chunk> chunks = new ArrayList<>();
    for (FileInput file : req.files()) {
      String path = file.path() == null ? "" : file.path();
      if (path.isEmpty() || path.getBytes(StandardCharsets.UTF_8).length > MAX_PATH_LENGTH) {
        throw badRequest("Every file needs a \"path\" of up to 500 characters.");
      }
      String content = fileText(file);
      if (content.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_BYTES) {
        throw new ApiException(413, "too_large", path + " is larger than " + MAX_FILE_BYTES + " bytes.");
      }
      chunks.addAll(Chunker.split(path, content));
      if (chunks.size() > MAX_CHUNKS) {
        throw new ApiException(413, "too_large", "The files make more than " + MAX_CHUNKS + " chunks.");
      }
    }

    List<String> texts = new ArrayList<>();
    for (Chunk c : chunks) {
      texts.add(c.text());
    }
    List<float[]> vectors;
    try {
      vectors = embedder.embed(texts, Embedder.Kind.DOCUMENT);
    } catch (Exception e) {
      log.error("embedding failed request_id={}", RequestFilter.requestId(request), e);
      throw new ApiException(502, "embedding_unavailable", "The embedding provider could not be reached.");
    }

    List<Stored> stored = new ArrayList<>();
    for (int i = 0; i < chunks.size(); i++) {
      stored.add(new Stored(chunks.get(i), vectors.get(i)));
    }
    store.replaceRepo(claims.tenant(), req.repo(), req.ref(), stored);

    log.info("indexed request_id={} tenant={} repo={} ref={} files={} chunks={}", RequestFilter.requestId(request),
        claims.tenant(), req.repo(), req.ref(), req.files().size(), chunks.size());
    return indexResponse(req.repo(), req.ref(), "indexed", req.files().size(), chunks.size());
  }

  @PostMapping("/v1/search")
  @RequireScope(Claims.SEARCH)
  public Map<String, Object> search(HttpServletRequest request) throws Exception {
    Claims claims = AuthInterceptor.claimsOf(request);
    SearchRequest req = JsonBody.read(request, MAX_SEARCH_BODY, SearchRequest.class);

    if (req.repo() == null || !req.repo().matches(REPO_PATTERN)) {
      throw badRequest("\"repo\" must look like owner/name.");
    }
    String query = req.query() == null ? "" : req.query();
    if (query.isEmpty() || query.getBytes(StandardCharsets.UTF_8).length > MAX_QUERY_CHARS) {
      throw badRequest("\"query\" must be 1 to " + MAX_QUERY_CHARS + " characters.");
    }
    String keywords = req.keywords() == null ? query : req.keywords();
    if (keywords.getBytes(StandardCharsets.UTF_8).length > MAX_QUERY_CHARS) {
      throw badRequest("\"keywords\" must be at most " + MAX_QUERY_CHARS + " characters.");
    }
    int topK = (req.topK() == null || req.topK() == 0) ? DEFAULT_TOP_K : req.topK();
    if (topK < 1 || topK > MAX_TOP_K) {
      throw badRequest("\"topK\" must be between 1 and " + MAX_TOP_K + ".");
    }
    List<String> exclude = req.excludePaths() == null ? List.of() : req.excludePaths();
    if (exclude.size() > MAX_EXCLUDE) {
      throw badRequest("\"excludePaths\" may hold at most " + MAX_EXCLUDE + " paths.");
    }

    List<float[]> vectors;
    try {
      vectors = embedder.embed(List.of(query), Embedder.Kind.QUERY);
    } catch (Exception e) {
      log.error("query embedding failed request_id={}", RequestFilter.requestId(request), e);
      throw new ApiException(502, "embedding_unavailable", "The embedding provider could not be reached.");
    }
    if (vectors.size() != 1) {
      throw new ApiException(502, "embedding_unavailable", "The embedding provider could not be reached.");
    }

    List<Match> matches = store.search(claims.tenant(), req.repo(), vectors.get(0), keywords, topK, exclude);
    return Map.of("results", matches);
  }

  @GetMapping("/v1/repos/{owner}/{name}")
  @RequireScope(Claims.SEARCH)
  public Map<String, String> repoStatus(@PathVariable String owner, @PathVariable String name,
      HttpServletRequest request) throws Exception {
    Claims claims = AuthInterceptor.claimsOf(request);
    String repo = checkedRepo(owner, name);
    String ref = store.indexedRef(claims.tenant(), repo);
    if (ref == null) {
      throw new ApiException(404, "not_found", "That repository is not indexed.");
    }
    return Map.of("repo", repo, "ref", ref);
  }

  @DeleteMapping("/v1/repos/{owner}/{name}")
  @RequireScope(Claims.INDEX)
  public ResponseEntity<Void> deleteRepo(@PathVariable String owner, @PathVariable String name,
      HttpServletRequest request) throws Exception {
    Claims claims = AuthInterceptor.claimsOf(request);
    String repo = checkedRepo(owner, name);
    if (!store.deleteRepo(claims.tenant(), repo)) {
      throw new ApiException(404, "not_found", "That repository is not indexed.");
    }
    return ResponseEntity.noContent().build();
  }

  // Any other path or method gets a JSON 404.
  @RequestMapping("/**")
  public ResponseEntity<Object> notFound() {
    return ApiErrors.error(404, "not_found", "No such route.");
  }

  private static String checkedRepo(String owner, String name) throws ApiException {
    String repo = owner + "/" + name;
    if (!repo.matches(REPO_PATTERN)) {
      throw badRequest("The repo must look like owner/name.");
    }
    return repo;
  }

  // Returns the file's text, decoding contentBase64 if that is what was sent.
  private static String fileText(FileInput file) throws ApiException {
    String content = file.content() == null ? "" : file.content();
    String encoded = file.contentBase64() == null ? "" : file.contentBase64();
    if (encoded.isEmpty()) {
      return content;
    }
    if (!content.isEmpty()) {
      throw badRequest(file.path() + ": send content or contentBase64, not both.");
    }
    try {
      return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      throw badRequest(file.path() + ": contentBase64 is not valid base64.");
    }
  }

  private static Map<String, Object> indexResponse(String repo, String ref, String status, int files, int chunks) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("repo", repo);
    body.put("ref", ref);
    body.put("status", status);
    body.put("files", files);
    body.put("chunks", chunks);
    return body;
  }

  private static ApiException badRequest(String message) {
    return new ApiException(400, "invalid_request", message);
  }
}
