package io.github.chxragsaxena.pullwise.backend.service;

import io.github.chxragsaxena.pullwise.backend.ai.ContextSnippet;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.github.PullRequestRef;
import io.github.chxragsaxena.pullwise.backend.knowledge.KnowledgeClient;
import io.github.chxragsaxena.pullwise.backend.knowledge.KnowledgeClient.Snippet;
import io.github.chxragsaxena.pullwise.backend.lang.Languages;
import io.github.chxragsaxena.pullwise.backend.review.ChangedFile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Finds code elsewhere in the repository related to a pull request, through the knowledge service.
public class RelatedCode {

  static final int MAX_QUERY_FILES = 5;
  static final int QUERY_CHARS = 1500;
  static final int SNIPPETS_PER_QUERY = 3;
  static final int MAX_SNIPPETS = 6;

  private final KnowledgeClient knowledge;
  private final GitHubClient github;

  public RelatedCode(KnowledgeClient knowledge, GitHubClient github) {
    this.knowledge = knowledge;
    this.github = github;
  }

  // Indexes the repository at sha if needed, then searches with each changed file's diff.
  public List<ContextSnippet> find(String tenant, String repo, PullRequestRef ref, String sha, String token,
      List<ChangedFile> changed, String requestId) throws Exception {
    String have = knowledge.indexedRef(tenant, repo, requestId);
    if (have == null || !have.equals(sha)) {
      List<GitHubClient.SourceFile> files = github.repositoryFiles(ref, sha, token);
      if (files.isEmpty()) {
        return List.of();
      }
      List<KnowledgeClient.SourceFile> send = new ArrayList<>();
      for (GitHubClient.SourceFile f : files) {
        send.add(new KnowledgeClient.SourceFile(f.path(), f.content()));
      }
      knowledge.index(tenant, repo, sha, send, requestId);
    }

    List<String> exclude = new ArrayList<>();
    for (ChangedFile f : changed) {
      exclude.add(f.path());
    }

    List<Snippet> found = new ArrayList<>();
    int queries = 0;
    for (ChangedFile f : changed) {
      if (f.patch() == null || f.patch().isEmpty() || queries >= MAX_QUERY_FILES) {
        continue;
      }
      queries++;
      String query = f.patch().length() > QUERY_CHARS ? f.patch().substring(0, QUERY_CHARS) : f.patch();
      found.addAll(knowledge.search(tenant, repo, query, SNIPPETS_PER_QUERY, exclude, requestId));
    }
    return pickSnippets(found);
  }

  // Keeps the best distinct code snippets across all the searches.
  static List<ContextSnippet> pickSnippets(List<Snippet> found) {
    List<Snippet> sorted = new ArrayList<>(found);
    sorted.sort(Comparator.comparingDouble(Snippet::score).reversed());

    Set<String> seen = new HashSet<>();
    List<ContextSnippet> out = new ArrayList<>();
    for (Snippet sn : sorted) {
      String key = sn.path() + ":" + sn.startLine();
      // The index also holds docs for Ask; a code review only wants related code.
      if (seen.contains(key) || Languages.detect(sn.path()).isEmpty()) {
        continue;
      }
      seen.add(key);
      out.add(new ContextSnippet(sn.path(), sn.startLine(), sn.endLine(), sn.content()));
      if (out.size() == MAX_SNIPPETS) {
        break;
      }
    }
    return out;
  }
}
