package io.github.chxragsaxena.pullwise.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

// Talks to GitHub's OAuth endpoints for one registered OAuth App.
public class GitHubOAuth {

  // "repo" lets PullWise read the user's private repositories.
  static final String SCOPE = "repo";

  // What GitHub returns from a code exchange or refresh. expiresAt is null for tokens that never expire.
  public record Token(String accessToken, String refreshToken, Instant expiresAt) {}

  private final String clientId;
  private final String clientSecret;
  private final String redirectUrl;
  private final String authorizeUrl;
  private final String tokenUrl;
  private final String userUrl;
  private final HttpClient http = HttpClient.newHttpClient();
  private final ObjectMapper json = new ObjectMapper();

  public GitHubOAuth(String clientId, String clientSecret, String redirectUrl) {
    this(clientId, clientSecret, redirectUrl, "https://github.com/login/oauth/authorize",
        "https://github.com/login/oauth/access_token", "https://api.github.com/user");
  }

  // Lets tests point at a fake GitHub.
  public GitHubOAuth(String clientId, String clientSecret, String redirectUrl,
      String authorizeUrl, String tokenUrl, String userUrl) {
    this.clientId = clientId;
    this.clientSecret = clientSecret;
    this.redirectUrl = redirectUrl;
    this.authorizeUrl = authorizeUrl;
    this.tokenUrl = tokenUrl;
    this.userUrl = userUrl;
  }

  // Where to send the browser to sign in.
  public String authorizeUrl(String state) {
    Map<String, String> q = new LinkedHashMap<>();
    q.put("client_id", clientId);
    q.put("redirect_uri", redirectUrl);
    q.put("scope", SCOPE);
    q.put("state", state);
    return authorizeUrl + "?" + form(q);
  }

  // Trades the code from the callback for a token.
  public Token exchange(String code) throws Exception {
    Map<String, String> f = new LinkedHashMap<>();
    f.put("client_id", clientId);
    f.put("client_secret", clientSecret);
    f.put("code", code);
    f.put("redirect_uri", redirectUrl);
    return requestToken(f);
  }

  // Trades a refresh token for a new access token.
  public Token refresh(String refreshToken) throws Exception {
    Map<String, String> f = new LinkedHashMap<>();
    f.put("client_id", clientId);
    f.put("client_secret", clientSecret);
    f.put("grant_type", "refresh_token");
    f.put("refresh_token", refreshToken);
    return requestToken(f);
  }

  private Token requestToken(Map<String, String> formFields) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl))
        .timeout(Duration.ofSeconds(15))
        .header("Content-Type", "application/x-www-form-urlencoded")
        .header("Accept", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(form(formFields)))
        .build();
    JsonNode body = json.readTree(http.send(request, HttpResponse.BodyHandlers.ofString()).body());
    if (!body.path("error").asText("").isEmpty()) {
      throw new IllegalStateException("github oauth error: " + body.path("error").asText() + ": "
          + body.path("error_description").asText(""));
    }
    String access = body.path("access_token").asText("");
    if (access.isEmpty()) {
      throw new IllegalStateException("github oauth: response had no access token");
    }
    int expiresIn = body.path("expires_in").asInt(0);
    Instant expiresAt = expiresIn > 0 ? Instant.now().plusSeconds(expiresIn) : null;
    return new Token(access, body.path("refresh_token").asText(""), expiresAt);
  }

  // Reads the profile of the account that owns the token.
  public GitHubProfile fetchProfile(String accessToken) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create(userUrl))
        .timeout(Duration.ofSeconds(15))
        .header("Authorization", "Bearer " + accessToken)
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .GET().build();
    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) {
      throw new IllegalStateException("github profile: unexpected status " + response.statusCode());
    }
    JsonNode b = json.readTree(response.body());
    return new GitHubProfile(b.path("id").asLong(), b.path("login").asText(""), b.path("name").asText(""),
        b.path("email").asText(""), b.path("avatar_url").asText(""));
  }

  private static String form(Map<String, String> fields) {
    StringBuilder sb = new StringBuilder();
    for (Map.Entry<String, String> e : fields.entrySet()) {
      if (sb.length() > 0) {
        sb.append('&');
      }
      sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)).append('=')
          .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
    }
    return sb.toString();
  }
}
