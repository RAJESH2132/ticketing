package com.ticketing.identity.internal.infra;

import java.time.Instant;
import java.util.UUID;

/**
 * One active session as the list needs it (P1-T3 3c): not an entity, just these 5 values, built
 * straight from the query with SELECT new. A top-level class on purpose: Hibernate resolves the
 * name in "SELECT new ..." as a class name, and a nested record's real name contains '$'.
 */
public record SessionRow(
    UUID id, String userAgent, String ip, Instant startedAt, Instant lastUsedAt) {}
