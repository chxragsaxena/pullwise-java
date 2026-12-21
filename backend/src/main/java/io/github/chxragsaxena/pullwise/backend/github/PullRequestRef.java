package io.github.chxragsaxena.pullwise.backend.github;

import java.net.URI;

// Identifies a pull request: owner/repo#number.
public record PullRequestRef(String owner, String repo, int number) {

  @Override
  public String toString() {
    return owner + "/" + repo + "#" + number;
  }

  // Parses a link like https://github.com/owner/repo/pull/123; returns null if it is not one.
  public static PullRequestRef parseUrl(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    raw = raw.strip();
    if (!raw.contains("://")) {
      raw = "https://" + raw;
    }
    URI uri;
    try {
      uri = URI.create(raw);
    } catch (IllegalArgumentException e) {
      return null;
    }
    if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
      return null;
    }
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
    if (!host.equals("github.com") && !host.equals("www.github.com")) {
      return null;
    }
    String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("^/+|/+$", "");
    String[] parts = path.split("/");
    if (parts.length < 4 || !parts[2].equals("pull") || parts[0].isEmpty() || parts[1].isEmpty()) {
      return null;
    }
    try {
      int number = Integer.parseInt(parts[3]);
      return number >= 1 ? new PullRequestRef(parts[0], parts[1], number) : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }
}
