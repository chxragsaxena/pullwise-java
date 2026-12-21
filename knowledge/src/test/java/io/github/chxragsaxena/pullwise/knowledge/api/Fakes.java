package io.github.chxragsaxena.pullwise.knowledge.api;

import io.github.chxragsaxena.pullwise.knowledge.embed.Embedder;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

// In-memory stand-ins for the database and Cohere, used by the API tests.
@TestConfiguration
public class Fakes {

  @Bean
  public FakeStore fakeStore() {
    return new FakeStore();
  }

  @Bean
  public FakeEmbedder fakeEmbedder() {
    return new FakeEmbedder();
  }

  public static class FakeStore implements KnowledgeStore {
    public final Map<String, List<Stored>> repos = new HashMap<>();
    public final Map<String, String> refs = new HashMap<>();
    public final List<String> tenantsSeen = new ArrayList<>();
    public final List<String> keywordsSeen = new ArrayList<>();
    public boolean reachable = true;
    public boolean failReplace = false;

    public void reset() {
      repos.clear();
      refs.clear();
      tenantsSeen.clear();
      keywordsSeen.clear();
      reachable = true;
      failReplace = false;
    }

    @Override
    public String indexedRef(String tenant, String repo) {
      tenantsSeen.add(tenant);
      return refs.get(tenant + "|" + repo);
    }

    @Override
    public void replaceRepo(String tenant, String repo, String ref, List<Stored> chunks) {
      tenantsSeen.add(tenant);
      if (failReplace) {
        throw new IllegalStateException("disk full");
      }
      repos.put(tenant + "|" + repo, chunks);
      refs.put(tenant + "|" + repo, ref);
    }

    @Override
    public List<Match> search(String tenant, String repo, float[] query, String keywords, int topK,
        List<String> excludePaths) {
      tenantsSeen.add(tenant);
      keywordsSeen.add(keywords);
      List<Match> out = new ArrayList<>();
      for (Stored s : repos.getOrDefault(tenant + "|" + repo, List.of())) {
        if (!excludePaths.contains(s.chunk().path())) {
          out.add(new Match(s.chunk().path(), s.chunk().startLine(), s.chunk().endLine(), s.chunk().content(), 0.9));
        }
      }
      out.sort(Comparator.comparing(Match::path));
      return out.size() > topK ? out.subList(0, topK) : out;
    }

    @Override
    public boolean deleteRepo(String tenant, String repo) {
      tenantsSeen.add(tenant);
      refs.remove(tenant + "|" + repo);
      return repos.remove(tenant + "|" + repo) != null;
    }

    @Override
    public boolean isReachable() {
      return reachable;
    }
  }

  public static class FakeEmbedder implements Embedder {
    public int calls = 0;
    public boolean fail = false;

    @Override
    public List<float[]> embed(List<String> texts, Kind kind) throws Exception {
      calls++;
      if (fail) {
        throw new Exception("cohere is down at 10.0.0.7");
      }
      List<float[]> out = new ArrayList<>();
      for (int i = 0; i < texts.size(); i++) {
        out.add(new float[DIMENSION]);
      }
      return out;
    }
  }
}
