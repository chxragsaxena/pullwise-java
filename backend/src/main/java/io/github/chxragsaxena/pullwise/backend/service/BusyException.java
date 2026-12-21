package io.github.chxragsaxena.pullwise.backend.service;

// Too many reviews are waiting or running.
public class BusyException extends RuntimeException {
  public BusyException() {
    super("too many reviews in progress, try again shortly");
  }
}
