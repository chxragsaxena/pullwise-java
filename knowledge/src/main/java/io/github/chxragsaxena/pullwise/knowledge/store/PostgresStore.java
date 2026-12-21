package io.github.chxragsaxena.pullwise.knowledge.store;

import io.github.chxragsaxena.pullwise.knowledge.chunk.Words;
import io.github.chxragsaxena.pullwise.knowledge.embed.Embedder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

// Keeps chunks and vectors in PostgreSQL with pgvector.
public class PostgresStore implements KnowledgeStore {

  // Each of the two searches gives at least this many candidates before they are merged.
  static final int MIN_CANDIDATES = 30;

  // Ranks by vector similarity only.
  static final String VECTOR_ONLY_SQL = """
      SELECT path, start_line, end_line, content, 1 - (embedding <=> ?::vector) AS score
      FROM chunks
      WHERE tenant = ? AND repo = ? AND NOT (path = ANY(?::text[]))
      ORDER BY embedding <=> ?::vector
      LIMIT ?""";

  // Merges the vector ranking and the keyword ranking with reciprocal rank fusion (k = 60).
  static final String HYBRID_SQL = """
      WITH vec AS (
        SELECT id, row_number() OVER (ORDER BY d) AS r
        FROM (SELECT id, embedding <=> ?::vector AS d
              FROM chunks
              WHERE tenant = ? AND repo = ? AND NOT (path = ANY(?::text[]))
              ORDER BY d
              LIMIT ?) v),
      txt AS (
        SELECT id, row_number() OVER (ORDER BY rank DESC, id) AS r
        FROM (SELECT id, ts_rank_cd(search, q) AS rank
              FROM chunks, to_tsquery('simple', ?) q
              WHERE tenant = ? AND repo = ? AND NOT (path = ANY(?::text[])) AND search @@ q
              ORDER BY rank DESC, id
              LIMIT ?) t),
      fused AS (
        SELECT id, sum(1.0 / (60 + r)) AS rrf
        FROM (SELECT id, r FROM vec UNION ALL SELECT id, r FROM txt) u
        GROUP BY id)
      SELECT c.path, c.start_line, c.end_line, c.content, 1 - (c.embedding <=> ?::vector) AS score
      FROM fused f JOIN chunks c ON c.id = f.id
      ORDER BY f.rrf DESC, c.id
      LIMIT ?""";

  private final DataSource db;

  public PostgresStore(DataSource db) {
    this.db = db;
  }

  @Override
  public String indexedRef(String tenant, String repo) throws Exception {
    try (Connection conn = db.getConnection();
        PreparedStatement st = conn.prepareStatement(
            "SELECT ref FROM indexed_repos WHERE tenant = ? AND repo = ?")) {
      st.setString(1, tenant);
      st.setString(2, repo);
      try (ResultSet rs = st.executeQuery()) {
        return rs.next() ? rs.getString(1) : null;
      }
    }
  }

  @Override
  public void replaceRepo(String tenant, String repo, String ref, List<Stored> chunks) throws Exception {
    for (int i = 0; i < chunks.size(); i++) {
      int size = chunks.get(i).vector().length;
      if (size != Embedder.DIMENSION) {
        throw new IllegalArgumentException("chunk " + i + " has a " + size + "-dimension vector, want " + Embedder.DIMENSION);
      }
    }

    try (Connection conn = db.getConnection()) {
      conn.setAutoCommit(false);
      try {
        // Deleting the repo row also deletes its chunks (ON DELETE CASCADE).
        try (PreparedStatement st = conn.prepareStatement(
            "DELETE FROM indexed_repos WHERE tenant = ? AND repo = ?")) {
          st.setString(1, tenant);
          st.setString(2, repo);
          st.executeUpdate();
        }
        try (PreparedStatement st = conn.prepareStatement(
            "INSERT INTO indexed_repos (tenant, repo, ref) VALUES (?, ?, ?)")) {
          st.setString(1, tenant);
          st.setString(2, repo);
          st.setString(3, ref);
          st.executeUpdate();
        }
        try (PreparedStatement st = conn.prepareStatement(
            "INSERT INTO chunks (tenant, repo, path, start_line, end_line, content, embedding, path_words, content_words) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?::vector, ?, ?)")) {
          for (Stored s : chunks) {
            st.setString(1, tenant);
            st.setString(2, repo);
            st.setString(3, s.chunk().path());
            st.setInt(4, s.chunk().startLine());
            st.setInt(5, s.chunk().endLine());
            st.setString(6, s.chunk().content());
            st.setString(7, vectorLiteral(s.vector()));
            st.setString(8, Words.searchText(s.chunk().path()));
            st.setString(9, Words.searchText(s.chunk().content()));
            st.addBatch();
          }
          st.executeBatch();
        }
        conn.commit();
      } catch (Exception e) {
        // Nothing is saved: the previous index stays as it was.
        conn.rollback();
        throw e;
      }
    }
  }

  @Override
  public List<Match> search(String tenant, String repo, float[] query, String keywords, int topK,
      List<String> excludePaths) throws Exception {
    if (query.length != Embedder.DIMENSION) {
      throw new IllegalArgumentException("query vector has " + query.length + " dimensions, want " + Embedder.DIMENSION);
    }
    String vector = vectorLiteral(query);
    String[] exclude = excludePaths == null ? new String[0] : excludePaths.toArray(new String[0]);
    List<String> terms = Words.queryTerms(keywords);

    try (Connection conn = db.getConnection()) {
      PreparedStatement st;
      if (terms.isEmpty()) {
        st = conn.prepareStatement(VECTOR_ONLY_SQL);
        st.setString(1, vector);
        st.setString(2, tenant);
        st.setString(3, repo);
        st.setArray(4, conn.createArrayOf("text", exclude));
        st.setString(5, vector);
        st.setInt(6, topK);
      } else {
        int candidates = Math.max(MIN_CANDIDATES, topK * 5);
        st = conn.prepareStatement(HYBRID_SQL);
        // vec part
        st.setString(1, vector);
        st.setString(2, tenant);
        st.setString(3, repo);
        st.setArray(4, conn.createArrayOf("text", exclude));
        st.setInt(5, candidates);
        // txt part: the words are joined with OR
        st.setString(6, String.join(" | ", terms));
        st.setString(7, tenant);
        st.setString(8, repo);
        st.setArray(9, conn.createArrayOf("text", exclude));
        st.setInt(10, candidates);
        // final select
        st.setString(11, vector);
        st.setInt(12, topK);
      }

      List<Match> out = new ArrayList<>();
      try (st; ResultSet rs = st.executeQuery()) {
        while (rs.next()) {
          out.add(new Match(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getString(4), rs.getDouble(5)));
        }
      }
      return out;
    }
  }

  @Override
  public boolean deleteRepo(String tenant, String repo) throws Exception {
    try (Connection conn = db.getConnection();
        PreparedStatement st = conn.prepareStatement(
            "DELETE FROM indexed_repos WHERE tenant = ? AND repo = ?")) {
      st.setString(1, tenant);
      st.setString(2, repo);
      return st.executeUpdate() > 0;
    }
  }

  @Override
  public boolean isReachable() {
    try (Connection conn = db.getConnection()) {
      return conn.isValid(2);
    } catch (Exception e) {
      return false;
    }
  }

  // pgvector's text form of a vector: "[1.0,2.0,3.0]".
  static String vectorLiteral(float[] v) {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < v.length; i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(v[i]);
    }
    return sb.append(']').toString();
  }
}
