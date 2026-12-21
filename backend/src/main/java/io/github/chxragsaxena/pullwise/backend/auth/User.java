package io.github.chxragsaxena.pullwise.backend.auth;

// A signed-in PullWise user.
public record User(String id, String githubLogin, String name, String avatarUrl) {}
