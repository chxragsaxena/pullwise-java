package io.github.chxragsaxena.pullwise.knowledge.config;

import io.github.chxragsaxena.pullwise.knowledge.api.RequestFilter;
import io.github.chxragsaxena.pullwise.knowledge.auth.AuthInterceptor;
import io.github.chxragsaxena.pullwise.knowledge.auth.TokenVerifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// Creates the settings, the token check and the request filter.
@Configuration
public class AppConfig implements WebMvcConfigurer {

  static final List<String> SETTING_NAMES = List.of("ADDR", "DATABASE_URL", "DATABASE_SCHEMA", "COHERE_API_KEY",
      "JWT_SECRET", "JWT_ISSUER", "JWT_AUDIENCE", "TLS_CERT_FILE", "TLS_KEY_FILE", "TLS_CLIENT_CA_FILE");

  private final TokenVerifier verifier;

  public AppConfig(Environment environment) {
    KnowledgeConfig config = settings(environment);
    this.verifier = new TokenVerifier(config.jwtSecret, config.jwtIssuer, config.jwtAudience);
  }

  // Reads the settings from environment variables (or -D properties of the same name).
  public static KnowledgeConfig settings(Environment environment) {
    Map<String, String> values = new HashMap<>();
    for (String name : SETTING_NAMES) {
      values.put(name, environment.getProperty(name, ""));
    }
    return KnowledgeConfig.load(values);
  }

  @Bean
  public KnowledgeConfig knowledgeConfig(Environment environment) {
    return settings(environment);
  }

  @Bean
  public TokenVerifier tokenVerifier() {
    return verifier;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(new AuthInterceptor(verifier));
  }

  @Bean
  public FilterRegistrationBean<RequestFilter> requestFilter() {
    FilterRegistrationBean<RequestFilter> registration = new FilterRegistrationBean<>(new RequestFilter());
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
    return registration;
  }
}
