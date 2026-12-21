package io.github.chxragsaxena.pullwise.backend.config;

import com.zaxxer.hikari.HikariDataSource;
import io.github.chxragsaxena.pullwise.backend.ai.ClaudeProvider;
import io.github.chxragsaxena.pullwise.backend.ai.GroqProvider;
import io.github.chxragsaxena.pullwise.backend.analyzer.GoAnalyzer;
import io.github.chxragsaxena.pullwise.backend.analyzer.PythonAnalyzer;
import io.github.chxragsaxena.pullwise.backend.analyzer.TypeScriptAnalyzer;
import io.github.chxragsaxena.pullwise.backend.ai.Prompts;
import io.github.chxragsaxena.pullwise.backend.ai.ReviewProvider;
import io.github.chxragsaxena.pullwise.backend.api.App;
import io.github.chxragsaxena.pullwise.backend.ask.AskService;
import io.github.chxragsaxena.pullwise.backend.auth.AuthService;
import io.github.chxragsaxena.pullwise.backend.auth.GitHubOAuth;
import io.github.chxragsaxena.pullwise.backend.auth.TokenEncryptor;
import io.github.chxragsaxena.pullwise.backend.github.GitHubClient;
import io.github.chxragsaxena.pullwise.backend.knowledge.KnowledgeClient;
import io.github.chxragsaxena.pullwise.backend.knowledge.Tls;
import io.github.chxragsaxena.pullwise.backend.review.StaticAnalyzer;
import io.github.chxragsaxena.pullwise.backend.rules.RuleSkills;
import io.github.chxragsaxena.pullwise.backend.service.ReviewService;
import io.github.chxragsaxena.pullwise.backend.skills.Skill;
import io.github.chxragsaxena.pullwise.backend.skills.SkillLoader;
import io.github.chxragsaxena.pullwise.backend.store.Database;
import io.github.chxragsaxena.pullwise.backend.store.RepoHistoryStore;
import io.github.chxragsaxena.pullwise.backend.store.ReviewStore;
import io.github.chxragsaxena.pullwise.backend.store.RuleStore;
import io.github.chxragsaxena.pullwise.backend.store.UserStore;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.SSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

// Builds every part of the server from the settings, like the Go main function did.
@Configuration
@Profile("!test")
public class Wiring {

  private static final Logger log = LoggerFactory.getLogger(Wiring.class);

  @Bean(destroyMethod = "close")
  public HikariDataSource dataSource(Settings settings) throws Exception {
    HikariDataSource pool = Database.open(settings.databaseUrl);
    Database.migrate(pool);
    return pool;
  }

  @Bean(destroyMethod = "shutdown")
  public App app(Settings s, HikariDataSource db) throws Exception {
    List<Skill> skills = SkillLoader.load();
    log.info("skills loaded: count={}", skills.size());

    ReviewStore store = new ReviewStore(db);
    // The placeholder is the skill row that findings from users' own rules point at.
    List<Skill> rows = new ArrayList<>(skills);
    rows.add(RuleSkills.placeholder());
    store.syncSkills(rows);
    int interrupted = store.failInterrupted();
    if (interrupted > 0) {
      log.warn("marked reviews interrupted by the previous shutdown as failed: count={}", interrupted);
    }

    if (s.githubToken.isEmpty()) {
      log.warn("GITHUB_TOKEN is not set: GitHub allows only 60 API requests per hour without one");
    }
    GitHubClient github = new GitHubClient(s.githubToken);

    List<StaticAnalyzer> analyzers = List.of(
        new GoAnalyzer(SkillLoader.complexityThreshold(skills, "go")),
        new TypeScriptAnalyzer(SkillLoader.complexityThreshold(skills, "typescript")),
        new PythonAnalyzer(SkillLoader.complexityThreshold(skills, "python")));

    GroqProvider groq = null;
    if (!s.groqApiKey.isEmpty()) {
      groq = new GroqProvider(s.groqApiKey, Prompts.systemPrompt());
    }
    // Reviews use Claude when its key is set, otherwise Groq; questions always use Groq.
    ReviewProvider reviewer = groq;
    if (!s.anthropicApiKey.isEmpty()) {
      reviewer = new ClaudeProvider(s.anthropicApiKey, Prompts.systemPrompt(), s.claudeModel, null);
      log.info("AI reviews use Claude: model={}", s.claudeModel);
    } else if (groq == null) {
      log.warn("GROQ_API_KEY is not set: the AI review pass is disabled, reviews will be deterministic-only");
    }

    KnowledgeClient knowledge = null;
    if (!s.knowledgeUrl.isEmpty()) {
      SSLContext tls = null;
      if (!s.knowledgeTlsCaFile.isEmpty() || !s.knowledgeTlsCertFile.isEmpty()) {
        tls = Tls.clientContext(s.knowledgeTlsCertFile, s.knowledgeTlsKeyFile, s.knowledgeTlsCaFile);
      }
      knowledge = new KnowledgeClient(s.knowledgeUrl, s.knowledgeJwtSecret, s.knowledgeJwtIssuer, s.knowledgeJwtAudience, tls);
      log.info("repository knowledge base enabled: url={} mutual_tls={}", s.knowledgeUrl, !s.knowledgeTlsCertFile.isEmpty());
    } else {
      log.warn("KNOWLEDGE_URL is not set: the AI pass will not see code beyond the diff");
    }

    ReviewService reviews = new ReviewService(store, new RuleStore(db), github, skills, analyzers, reviewer, knowledge,
        s.maxConcurrentReviews, s.maxQueuedReviews, s.reviewTimeout);
    // Questions need both the knowledge base and the AI; otherwise the endpoint reports "unavailable".
    AskService ask = new AskService(knowledge, github, reviews, groq, Prompts.askPrompt());

    AuthService auth = null;
    if (!s.githubOAuthClientId.isEmpty()) {
      UserStore users = new UserStore(db);
      GitHubOAuth oauth = new GitHubOAuth(s.githubOAuthClientId, s.githubOAuthClientSecret, s.githubOAuthRedirectUrl);
      auth = new AuthService(oauth, new TokenEncryptor(s.sessionSecret), users);
      int expired = users.deleteExpiredSessions();
      if (expired > 0) {
        log.info("deleted expired sessions: count={}", expired);
      }
    } else {
      log.warn("GITHUB_OAUTH_CLIENT_ID is not set: GitHub login is disabled");
    }

    return new App(s, reviews, store, new RuleStore(db), new RepoHistoryStore(db), auth, ask);
  }
}
