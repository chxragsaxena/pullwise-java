package io.github.chxragsaxena.pullwise.backend.github;

// A non-success response from GitHub.
public class GitHubException extends RuntimeException {

  public final int status;
  public final boolean rateLimited;

  public GitHubException(int status, String message, boolean rateLimited) {
    super("github: " + status + " " + message);
    this.status = status;
    this.rateLimited = rateLimited;
  }

  // The pull request or file does not exist, or is private.
  public boolean isNotFound() {
    return status == 404;
  }

  // A file bigger than we are willing to download.
  public boolean isTooLarge() {
    return status == 413;
  }
}
