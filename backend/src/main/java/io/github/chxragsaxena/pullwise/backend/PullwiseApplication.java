package io.github.chxragsaxena.pullwise.backend;

import io.github.chxragsaxena.pullwise.backend.config.Settings;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

// The PullWise REST API. We build the database connection ourselves from DATABASE_URL.
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
public class PullwiseApplication {

  public static void main(String[] args) throws Exception {
    Settings settings = Settings.load(Settings.environmentWithDotEnv());
    SpringApplication app = new SpringApplication(PullwiseApplication.class);
    app.setDefaultProperties(serverProperties(settings.addr));
    app.addInitializers(context -> context.getBeanFactory().registerSingleton("settings", settings));
    app.run(args);
  }

  // Turns ADDR (":8080" or "host:8080") into Spring's server settings.
  static Map<String, Object> serverProperties(String addr) {
    Map<String, Object> props = new HashMap<>();
    int colon = addr.lastIndexOf(':');
    String host = colon >= 0 ? addr.substring(0, colon) : "";
    String port = colon >= 0 ? addr.substring(colon + 1) : addr;
    if (!host.isEmpty()) {
      props.put("server.address", host);
    }
    props.put("server.port", port);
    return props;
  }
}
