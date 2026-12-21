package io.github.chxragsaxena.pullwise.backend.review;

// A pull request; only owner, repo and number are known when a review is created.
public class PullRequest {
  public String owner = "";
  public String repo = "";
  public int number;
  public String title = "";
  public String author = "";
  public String url = "";
  public String state = "";
  public String headSha = "";
  public int filesChanged;
  public int additions;
  public int deletions;
}
