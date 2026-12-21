package io.github.chxragsaxena.pullwise.backend.auth;

import java.time.Instant;

// A user's GitHub tokens, encrypted. refreshEnc and expiresAt are null for tokens that never expire.
public record StoredTokens(byte[] accessEnc, byte[] refreshEnc, Instant expiresAt) {}
