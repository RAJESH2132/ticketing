package com.ticketing.identity.internal.api;

import java.time.Instant;
import java.util.UUID;

/** One of my sessions as the client sees it: never a token, a hash or a user id. */
public record SessionResponse(
    UUID id, String userAgent, String ip, Instant startedAt, Instant lastUsedAt) {}
