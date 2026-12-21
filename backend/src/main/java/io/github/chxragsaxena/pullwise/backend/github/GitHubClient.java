package io.github.chxragsaxena.pullwise.backend.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

// Reads pull requests and repository files from the GitHub REST API.
// Every call takes the signed-in user's token; null means use the server's own token (or none).
public class GitHubClient {

  public static final String DEFAULT_BASE_URL = "https://api.github.com";

  static final int FILES_PER_PAGE = 100;
  // GitHub's own limit on files listed for one pull request.
  static final int MAX_FILES = 3000;
  static final int MAX_CONTENT_BYTES = 2 << 20;

  // Limits for downloading a whole repository to index it.
  static final long MAX_ARCHIVE_BYTES = 100L << 20;
  static final int MAX_REPO_FILES = 400;
  static final int MAX_REPO_FILE_BYTES = 100_000;
  static final int MAX_REPO_TOTAL_BYTES = 8 << 20;

  static final Set<String> SKIPPED_DIRS = Set.of("node_modules", "vendor", ".git", "dist", "build",
      "third_party", "testdata", "__pycache__", ".venv", "venv");
  // Docs and project files are indexed too, so "how do I run it?" has something to find.
  static final Set<String> DOC_EXTENSIONS = Set.of(".md", ".mdx", ".rst", ".sql", ".yml", ".yaml", ".toml");
  static final Set<String> DOC_FILE_NAMES = Set.of("Dockerfile", "Makefile", ".env.example", "go.mod", "package.json");

  // Pull request metadata.
  public record PullRequestInfo(String title, String author, String url, String state, String headSha,
      String baseSha, int filesChanged, int additions, int deletions) {}

  // One file of a pull request.
  public record PrFile(String path, String status, int additions, int deletions, String patch) {}

  // One source file of a repository.
  public record SourceFile(String path, String content) {}

  private final String baseUrl;
  private final String serverToken;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
  private final ObjectMapper json = new ObjectMapper();

  public GitHubClient(String serverToken) {
    this(DEFAULT_BASE_URL, serverToken);
  }

  public GitHubClient(String baseUrl, String serverToken) {
    this.baseUrl = baseUrl.replaceAll("/+$", "");
    this.serverToken = serverToken == null ? "" : serverToken;
  }

  public PullRequestInfo fetchPullRequest(PullRequestRef ref, String userToken) throws Exception {
    JsonNode b = json.readTree(get(pullPath(ref), "application/vnd.github+json", userToken, Duration.ofSeconds(30)));
    return new PullRequestInfo(b.path("title").asText(), b.path("user").path("login").asText(),
        b.path("html_url").asText(), b.path("state").asText(), b.path("head").path("sha").asText(),
        b.path("base").path("sha").asText(), b.path("changed_files").asInt(),
        b.path("additions").asInt(), b.path("deletions").asInt());
  }

  public List<PrFile> listFiles(PullRequestRef ref, String userToken) throws Exception {
    List<PrFile> files = new ArrayList<>();
    for (int page = 1; files.size() < MAX_FILES; page++) {
      String path = pullPath(ref) + "/files?per_page=" + FILES_PER_PAGE + "&page=" + page;
      JsonNode batch = json.readTree(get(path, "application/vnd.github+json", userToken, Duration.ofSeconds(30)));
      for (JsonNode f : batch) {
        files.add(new PrFile(f.path("filename").asText(), f.path("status").asText(),
            f.path("additions").asInt(), f.path("deletions").asInt(), f.path("patch").asText("")));
      }
      if (batch.size() < FILES_PER_PAGE) {
        break;
      }
    }
    return files;
  }

  // A file's full text at a commit. Throws GitHubException 413 if it is too large.
  public String fileContent(PullRequestRef ref, String path, String sha, String userToken) throws Exception {
    StringBuilder escaped = new StringBuilder();
    for (String segment : path.split("/")) {
      escaped.append('/').append(escape(segment));
    }
    String apiPath = "/repos/" + escape(ref.owner()) + "/" + escape(ref.repo()) + "/contents" + escaped + "?ref=" + escape(sha);
    try (InputStream in = getStream(apiPath, "application/vnd.github.raw+json", userToken, Duration.ofSeconds(30))) {
      byte[] data = in.readNBytes(MAX_CONTENT_BYTES + 1);
      if (data.length > MAX_CONTENT_BYTES) {
        throw new GitHubException(413, "file too large", false);
      }
      return new String(data, StandardCharsets.UTF_8);
    }
  }

  // The latest commit of the repository's default branch.
  public String defaultBranchSha(PullRequestRef ref, String userToken) throws Exception {
    String path = "/repos/" + escape(ref.owner()) + "/" + escape(ref.repo()) + "/commits/HEAD";
    String sha = new String(get(path, "application/vnd.github.sha", userToken, Duration.ofSeconds(30)),
        StandardCharsets.UTF_8).strip();
    if (!sha.matches("[0-9a-f]{40}")) {
      throw new IllegalStateException("resolve default branch of " + ref.owner() + "/" + ref.repo() + ": unexpected response");
    }
    return sha;
  }

  // The repository's source and doc files at a commit, within the size limits, sorted by path.
  public List<SourceFile> repositoryFiles(PullRequestRef ref, String sha, String userToken) throws Exception {
    String path = "/repos/" + escape(ref.owner()) + "/" + escape(ref.repo()) + "/tarball/" + escape(sha);
    try (InputStream body = getStream(path, "application/vnd.github+json", userToken, Duration.ofMinutes(2))) {
      return readArchive(new LimitedInputStream(body, MAX_ARCHIVE_BYTES));
    }
  }

  static List<SourceFile> readArchive(InputStream gzipped) throws Exception {
    List<SourceFile> files = new ArrayList<>();
    int total = 0;
    try (TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(gzipped))) {
      TarArchiveEntry entry;
      while ((entry = tar.getNextEntry()) != null) {
        if (!entry.isFile()) {
          continue;
        }
        // Every entry sits under one top-level folder named for the repo and commit.
        int slash = entry.getName().indexOf('/');
        if (slash < 0) {
          continue;
        }
        String name = entry.getName().substring(slash + 1);
        if (!wanted(name, entry.getSize())) {
          continue;
        }
        if (files.size() >= MAX_REPO_FILES || total + entry.getSize() > MAX_REPO_TOTAL_BYTES) {
          break; // out of budget: keep what we have
        }
        byte[] data = tar.readNBytes(MAX_REPO_FILE_BYTES + 1);
        if (data.length > MAX_REPO_FILE_BYTES || containsZeroByte(data)) {
          continue; // too large after all, or binary
        }
        files.add(new SourceFile(name, new String(data, StandardCharsets.UTF_8)));
        total += data.length;
      }
    }
    files.sort(Comparator.comparing(SourceFile::path));
    return files;
  }

  // Whether a file (path relative to the repo root) is worth indexing.
  static boolean wanted(String name, long size) {
    if (size == 0 || size > MAX_REPO_FILE_BYTES || (Languages.detect(name).isEmpty() && !isDoc(name))) {
      return false;
    }
    String[] parts = name.split("/");
    for (int i = 0; i < parts.length - 1; i++) {
      if (SKIPPED_DIRS.contains(parts[i])) {
        return false;
      }
    }
    String base = parts[parts.length - 1];
    return !(base.endsWith(".min.js") || base.endsWith(".pb.go") || base.endsWith("_generated.go")
        || base.endsWith(".d.ts") || base.startsWith("zz_generated"));
  }

  static boolean isDoc(String name) {
    String base = name.substring(name.lastIndexOf('/') + 1);
    int dot = base.lastIndexOf('.');
    String extension = dot < 0 ? "" : base.substring(dot).toLowerCase();
    return DOC_EXTENSIONS.contains(extension) || DOC_FILE_NAMES.contains(base);
  }

  private static boolean containsZeroByte(byte[] data) {
    for (byte b : data) {
      if (b == 0) {
        return true;
      }
    }
    return false;
  }

  private static String pullPath(PullRequestRef ref) {
    return "/repos/" + escape(ref.owner()) + "/" + escape(ref.repo()) + "/pulls/" + ref.number();
  }

  private static String escape(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private byte[] get(String path, String accept, String userToken, Duration timeout) throws Exception {
    try (InputStream in = getStream(path, accept, userToken, timeout)) {
      return in.readAllBytes();
    }
  }

  // Sends a GET; on a non-2xx answer throws GitHubException.
  private InputStream getStream(String path, String accept, String userToken, Duration timeout) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
        .timeout(timeout)
        .header("Accept", accept)
        .header("X-GitHub-Api-Version", "2022-11-28")
        .header("User-Agent", "pullwise");
    String token = (userToken != null && !userToken.isEmpty()) ? userToken : serverToken;
    if (!token.isEmpty()) {
      request.header("Authorization", "Bearer " + token);
    }
    HttpResponse<InputStream> response;
    try {
      response = http.send(request.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
    } catch (HttpTimeoutException e) {
      throw e;
    } catch (IOException e) {
      // GitHub sometimes drops a reused connection; like Go's client, retry a GET once on a fresh one.
      response = http.send(request.GET().build(), HttpResponse.BodyHandlers.ofInputStream());
    }
    int status = response.statusCode();
    if (status >= 200 && status <= 299) {
      return response.body();
    }

    String message = "";
    try (InputStream in = response.body()) {
      message = json.readTree(in.readNBytes(4096)).path("message").asText("");
    } catch (Exception e) {
      // The body is only extra detail; the status code is what matters.
    }
    String remaining = response.headers().firstValue("X-RateLimit-Remaining").orElse("");
    boolean rateLimited = status == 429
        || (status == 403 && (remaining.equals("0") || message.toLowerCase().contains("rate limit")));
    throw new GitHubException(status, message, rateLimited);
  }
}
