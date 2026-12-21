package io.github.chxragsaxena.pullwise.backend.auth;

import io.github.chxragsaxena.pullwise.backend.store.UserStore;
import java.time.Duration;
import java.time.Instant;

// The GitHub login flow, sessions, and the user's GitHub token for API calls on their behalf.
public class AuthService {

  public static final Duration SESSION_TTL = Duration.ofDays(30);
  // Refresh a GitHub token this long before it expires.
  static final Duration REFRESH_SKEW = Duration.ofMinutes(1);

  // A new session: the cookie value and when it expires.
  public record NewSession(String token, Instant expiresAt) {}

  // A started login: the GitHub URL to redirect to, and the state to keep in a cookie.
  public record LoginStart(String redirectUrl, String state) {}

  // Thrown when the login callback's state does not match the one we set.
  public static class StateMismatchException extends RuntimeException {
    public StateMismatchException() {
      super("oauth state mismatch");
    }
  }

  // Thrown when the user's GitHub token expired and cannot be refreshed: they must sign in again.
  public static class TokenExpiredException extends RuntimeException {
    public TokenExpiredException(String message) {
      super(message);
    }
  }

  private final GitHubOAuth oauth;
  private final TokenEncryptor crypt;
  private final UserStore store;

  public AuthService(GitHubOAuth oauth, TokenEncryptor crypt, UserStore store) {
    this.oauth = oauth;
    this.crypt = crypt;
    this.store = store;
  }

  public LoginStart login() {
    String state = Sessions.newState();
    return new LoginStart(oauth.authorizeUrl(state), state);
  }

  // Finishes a login: checks the state, saves the user and their tokens, and opens a session.
  public NewSession callback(String code, String gotState, String wantState) throws Exception {
    if (wantState == null || wantState.isEmpty() || !wantState.equals(gotState)) {
      throw new StateMismatchException();
    }
    GitHubOAuth.Token token = oauth.exchange(code);
    GitHubProfile profile = oauth.fetchProfile(token.accessToken());
    User user = store.upsertGitHubUser(profile);

    byte[] accessEnc = crypt.encrypt(token.accessToken());
    byte[] refreshEnc = null;
    Instant githubExpiresAt = null;
    if (!token.refreshToken().isEmpty()) {
      refreshEnc = crypt.encrypt(token.refreshToken());
      githubExpiresAt = token.expiresAt();
    }
    store.saveTokens(user.id(), accessEnc, refreshEnc, githubExpiresAt);

    String sessionToken = Sessions.newToken();
    Instant expiresAt = Instant.now().plus(SESSION_TTL);
    store.createSession(Sessions.hash(sessionToken), user.id(), expiresAt);
    return new NewSession(sessionToken, expiresAt);
  }

  // The signed-in user for a session cookie, or null.
  public User currentUser(String sessionToken) {
    return store.getSessionUser(Sessions.hash(sessionToken));
  }

  public void logout(String sessionToken) {
    store.deleteSession(Sessions.hash(sessionToken));
  }

  // The user's GitHub token, refreshed first if it is about to expire.
  // synchronized so two requests never refresh the same token at once.
  public synchronized String userGitHubToken(String userId) throws Exception {
    StoredTokens tokens = store.getTokens(userId);
    if (tokens == null || tokens.accessEnc() == null || tokens.accessEnc().length == 0) {
      throw new IllegalStateException("user has no stored github token");
    }
    boolean needsRefresh = tokens.expiresAt() != null
        && !tokens.expiresAt().isAfter(Instant.now().plus(REFRESH_SKEW));
    if (!needsRefresh) {
      return crypt.decrypt(tokens.accessEnc());
    }
    return refresh(userId, tokens);
  }

  private String refresh(String userId, StoredTokens tokens) throws Exception {
    if (tokens.refreshEnc() == null || tokens.refreshEnc().length == 0) {
      throw new TokenExpiredException("github access token expired");
    }
    GitHubOAuth.Token fresh;
    try {
      fresh = oauth.refresh(crypt.decrypt(tokens.refreshEnc()));
    } catch (Exception e) {
      // Expired or revoked refresh token: the user must sign in again.
      throw new TokenExpiredException("github access token expired: " + e.getMessage());
    }
    // GitHub rotates the refresh token; if none came back, keep the old one.
    byte[] refreshEnc = fresh.refreshToken().isEmpty() ? tokens.refreshEnc() : crypt.encrypt(fresh.refreshToken());
    store.saveTokens(userId, crypt.encrypt(fresh.accessToken()), refreshEnc, fresh.expiresAt());
    return fresh.accessToken();
  }
}
