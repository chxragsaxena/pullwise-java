package io.github.chxragsaxena.pullwise.knowledge.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.zaxxer.hikari.HikariDataSource;
import io.github.chxragsaxena.pullwise.knowledge.chunk.Chunk;
import io.github.chxragsaxena.pullwise.knowledge.embed.Embedder;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore.Match;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore.Stored;
import java.net.URI;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// Needs TEST_DATABASE_URL pointing at a pgvector database whose name ends in _test (it gets wiped).
class PostgresStoreTest {

  HikariDataSource pool;
  PostgresStore store;

  @BeforeEach
  void setUp() throws Exception {
    String url = System.getenv("TEST_DATABASE_URL");
    assumeTrue(url != null && !url.isEmpty(), "TEST_DATABASE_URL not set; skipping PostgreSQL tests");
    assertTrue(URI.create(url).getPath().endsWith("_test"), "TEST_DATABASE_URL must name a *_test database");

    pool = Database.open(url, "");
    try (Connection conn = pool.getConnection(); Statement st = conn.createStatement()) {
      st.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
    }
    Database.migrate(pool);
    store = new PostgresStore(pool);
  }

  @AfterEach
  void tearDown() {
    if (pool != null) {
      pool.close();
    }
  }

  // A vector with these first components and zeros after.
  static float[] vec(float... start) {
    float[] v = new float[Embedder.DIMENSION];
    System.arraycopy(start, 0, v, 0, start.length);
    return v;
  }

  static Stored stored(String path, float[] v) {
    return new Stored(new Chunk(path, 1, 5, "code of " + path), v);
  }

  static Stored code(String path, String content, float[] v) {
    return new Stored(new Chunk(path, 1, 5, content), v);
  }

  static List<String> paths(List<Match> matches) {
    List<String> out = new ArrayList<>();
    for (Match m : matches) {
      out.add(m.path());
    }
    return out;
  }

  @Test
  void migrateTwiceIsHarmless() throws Exception {
    Database.migrate(pool);
  }

  @Test
  void searchRanksByCosineSimilarity() throws Exception {
    store.replaceRepo("u1", "o/r", "sha1", List.of(
        stored("far.go", vec(0, 1)), stored("near.go", vec(1, 0.1f)), stored("same.go", vec(1, 0))));
    List<Match> got = store.search("u1", "o/r", vec(1, 0), "", 3, List.of());
    assertEquals(List.of("same.go", "near.go", "far.go"), paths(got));
    assertTrue(got.get(0).score() > 0.999);
    assertTrue(got.get(2).score() < 0.001);
    assertEquals(List.of("same.go"), paths(store.search("u1", "o/r", vec(1, 0), "", 1, List.of())));
  }

  @Test
  void tenantsCannotSeeEachOthersChunks() throws Exception {
    store.replaceRepo("u1", "o/secret", "a", List.of(stored("alice.go", vec(1))));
    store.replaceRepo("u2", "o/secret", "b", List.of(stored("bob.go", vec(1))));
    assertEquals(List.of("alice.go"), paths(store.search("u1", "o/secret", vec(1), "", 10, List.of())));
    assertEquals(List.of("bob.go"), paths(store.search("u2", "o/secret", vec(1), "", 10, List.of())));
    assertTrue(store.search("u3", "o/secret", vec(1), "", 10, List.of()).isEmpty());
    assertNull(store.indexedRef("u3", "o/secret"));

    // Deleting one tenant's repo leaves the other's alone.
    assertTrue(store.deleteRepo("u1", "o/secret"));
    assertEquals(1, store.search("u2", "o/secret", vec(1), "", 10, List.of()).size());
  }

  @Test
  void replaceRepoReplacesEverythingAndRecordsTheRef() throws Exception {
    store.replaceRepo("u1", "o/r", "old", List.of(stored("old.go", vec(1)), stored("gone.go", vec(1))));
    store.replaceRepo("u1", "o/r", "new", List.of(stored("new.go", vec(1))));
    assertEquals(List.of("new.go"), paths(store.search("u1", "o/r", vec(1), "", 10, List.of())));
    assertEquals("new", store.indexedRef("u1", "o/r"));
  }

  @Test
  void aFailedReplaceLeavesThePreviousIndexIntact() throws Exception {
    store.replaceRepo("u1", "o/r", "good", List.of(stored("keep.go", vec(1))));
    assertThrows(Exception.class, () -> store.replaceRepo("u1", "o/r", "bad",
        List.of(stored("fine.go", vec(1)), stored("x.go", new float[] {1, 2, 3}))));
    assertEquals(List.of("keep.go"), paths(store.search("u1", "o/r", vec(1), "", 10, List.of())));
    assertEquals("good", store.indexedRef("u1", "o/r"));
  }

  @Test
  void searchCanExcludePathsAndRejectsABadQuery() throws Exception {
    store.replaceRepo("u1", "o/r", "x", List.of(
        stored("a.go", vec(1)), stored("b.go", vec(1, 0.5f)), stored("c.go", vec(1, 1))));
    assertEquals(List.of("b.go"), paths(store.search("u1", "o/r", vec(1), "", 10, List.of("a.go", "c.go"))));
    assertThrows(IllegalArgumentException.class, () -> store.search("u1", "o/r", new float[] {1, 2}, "", 5, List.of()));
  }

  @Test
  void keywordsRescueAChunkTheVectorsMiss() throws Exception {
    List<Stored> chunks = new ArrayList<>();
    chunks.add(code("internal/embed/cohere.go", "type CohereEmbedder struct{}", vec(0, 1)));
    for (int i = 0; i < 5; i++) {
      chunks.add(code("decoy" + i + ".go", "package decoy", vec(1, i * 0.01f)));
    }
    store.replaceRepo("u1", "o/r", "x", chunks);

    assertFalse(paths(store.search("u1", "o/r", vec(1), "", 3, List.of())).contains("internal/embed/cohere.go"));
    List<Match> with = store.search("u1", "o/r", vec(1), "which model does the embedder use", 3, List.of());
    assertTrue(paths(with).contains("internal/embed/cohere.go"), "keywords did not help: " + paths(with));
  }

  @Test
  void keywordSearchStaysInsideTheTenantAndHonoursExclusions() throws Exception {
    store.replaceRepo("u1", "o/r", "x", List.of(code("secret_token.go", "func SecretToken() {}", vec(0, 1))));
    store.replaceRepo("u2", "o/r", "x", List.of(code("other.go", "package other", vec(1))));
    assertEquals(List.of("other.go"), paths(store.search("u2", "o/r", vec(1), "secret token", 10, List.of())));
    assertTrue(store.search("u1", "o/r", vec(1), "secret token", 10, List.of("secret_token.go")).isEmpty());
  }

  @Test
  void keywordsThatReduceToNothingFallBackToVectorSearch() throws Exception {
    store.replaceRepo("u1", "o/r", "x", List.of(stored("a.go", vec(1))));
    assertEquals(List.of("a.go"), paths(store.search("u1", "o/r", vec(1), "how does it?? the", 3, List.of())));
  }

  @Test
  void deleteRepoReportsWhetherAnythingWasDeleted() throws Exception {
    assertFalse(store.deleteRepo("u1", "o/none"));
    store.replaceRepo("u1", "o/r", "x", List.of(stored("a.go", vec(1))));
    assertTrue(store.deleteRepo("u1", "o/r"));
    try (Connection conn = pool.getConnection(); Statement st = conn.createStatement();
        ResultSet rs = st.executeQuery("SELECT count(*) FROM chunks")) {
      rs.next();
      assertEquals(0, rs.getInt(1));
    }
  }

  @Test
  void postgresUrlsBecomeJdbcUrls() {
    assertEquals("jdbc:postgresql://db:5432/knowledge?user=knowledge&password=p%40ss&sslmode=disable",
        Database.toJdbcUrl("postgres://knowledge:p%40ss@db:5432/knowledge?sslmode=disable"));
  }
}
