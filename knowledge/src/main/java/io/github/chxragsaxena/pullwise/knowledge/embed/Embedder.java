package io.github.chxragsaxena.pullwise.knowledge.embed;

import java.util.List;

// Turns texts into vectors, one per text, in the same order.
public interface Embedder {

  // Must match vector(1024) in the database migration.
  int DIMENSION = 1024;

  // DOCUMENT is code being stored; QUERY is a search question. Models embed them differently.
  enum Kind { DOCUMENT, QUERY }

  List<float[]> embed(List<String> texts, Kind kind) throws Exception;
}
