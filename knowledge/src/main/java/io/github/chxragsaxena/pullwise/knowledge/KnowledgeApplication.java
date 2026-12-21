package io.github.chxragsaxena.pullwise.knowledge;

import io.github.chxragsaxena.pullwise.knowledge.config.KnowledgeConfig;
import io.github.chxragsaxena.pullwise.knowledge.tls.DevCerts;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

// We build the database connection ourselves from DATABASE_URL, so Spring's own is turned off.
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
public class KnowledgeApplication {

  public static void main(String[] args) {
    // "devcerts" writes development certificates instead of starting the server.
    if (args.length > 0 && args[0].equals("devcerts")) {
      String[] rest = Arrays.copyOfRange(args, 1, args.length);
      System.exit(DevCerts.run(rest));
    }

    SpringApplication app = new SpringApplication(KnowledgeApplication.class);
    app.setDefaultProperties(KnowledgeConfig.serverProperties(System.getenv()));
    app.run(args);
  }
}
