package io.github.chxragsaxena.pullwise.backend.config;

import io.github.chxragsaxena.pullwise.backend.api.App;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

// Stops first on shutdown and ends open event streams, so the web server's graceful stop is not held up.
@Component
public class ShutdownSignal implements SmartLifecycle {

  private final App app;
  private volatile boolean running;

  public ShutdownSignal(App app) {
    this.app = app;
  }

  @Override
  public void start() {
    running = true;
  }

  @Override
  public void stop() {
    app.closing.set(true);
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  // The highest phase stops before everything else, the web server included.
  @Override
  public int getPhase() {
    return Integer.MAX_VALUE;
  }
}
