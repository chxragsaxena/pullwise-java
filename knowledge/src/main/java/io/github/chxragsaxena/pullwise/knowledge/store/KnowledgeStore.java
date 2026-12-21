package io.github.chxragsaxena.pullwise.knowledge.store;

import io.github.chxragsaxena.pullwise.knowledge.chunk.Chunk;
import java.util.List;

// What the API needs from the database. Every call is scoped to one tenant.
public interface KnowledgeStore {

  // A chunk with its embedding vector.
  record Stored(Chunk chunk, float[] vector) {}

  // One search result; score is cosine similarity (1 = identical, 0 = unrelated).
  record Match(String path, int startLine, int endLine, String content, double score) {}

  // The commit indexed for this repo, or null if it is not indexed.
  String indexedRef(String tenant, String repo) throws Exception;

  // Replaces the repo's whole index in one transaction.
  void replaceRepo(String tenant, String repo, String ref, List<Stored> chunks) throws Exception;

  List<Match> search(String tenant, String repo, float[] query, String keywords, int topK,
      List<String> excludePaths) throws Exception;

  // Returns true if there was an index to delete.
  boolean deleteRepo(String tenant, String repo) throws Exception;

  boolean isReachable();
}
