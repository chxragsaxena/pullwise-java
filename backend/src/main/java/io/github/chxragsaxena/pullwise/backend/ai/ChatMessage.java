package io.github.chxragsaxena.pullwise.backend.ai;

// One turn of a chat; role is "user" or "assistant".
public record ChatMessage(String role, String content) {}
