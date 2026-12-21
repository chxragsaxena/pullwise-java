package io.github.chxragsaxena.pullwise.knowledge.config;

import com.zaxxer.hikari.HikariDataSource;
import io.github.chxragsaxena.pullwise.knowledge.embed.CohereEmbedder;
import io.github.chxragsaxena.pullwise.knowledge.embed.Embedder;
import io.github.chxragsaxena.pullwise.knowledge.store.Database;
import io.github.chxragsaxena.pullwise.knowledge.store.KnowledgeStore;
import io.github.chxragsaxena.pullwise.knowledge.store.PostgresStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

// The real database and the real Cohere client. Tests use the "test" profile and supply fakes.
@Configuration
@Profile("!test")
public class ProductionConfig {

  private static final Logger log = LoggerFactory.getLogger(ProductionConfig.class);

  @Bean(destroyMethod = "close")
  public HikariDataSource dataSource(KnowledgeConfig config) throws Exception {
    HikariDataSource pool = Database.open(config.databaseUrl, config.databaseSchema);
    Database.migrate(pool);
    if (config.tlsCertFile.isEmpty()) {
      log.warn("TLS is off: only run this on a private network");
    }
    return pool;
  }

  @Bean
  public KnowledgeStore knowledgeStore(HikariDataSource dataSource) {
    return new PostgresStore(dataSource);
  }

  @Bean
  public Embedder embedder(KnowledgeConfig config) {
    return new CohereEmbedder(config.cohereKey);
  }
}
