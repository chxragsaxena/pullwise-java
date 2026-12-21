package io.github.chxragsaxena.pullwise.backend.auth;

// What GitHub tells us about the account that signed in.
public record GitHubProfile(long id, String login, String name, String email, String avatarUrl) {}
