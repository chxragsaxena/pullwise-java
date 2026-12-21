package io.github.chxragsaxena.pullwise.knowledge.auth;

import java.util.List;

// What a verified token says: whose data the call may touch, and what it may do.
public record Claims(String tenant, List<String> scopes) {

  public static final String INDEX = "index";
  public static final String SEARCH = "search";

  public boolean has(String scope) {
    return scopes.contains(scope);
  }
}
