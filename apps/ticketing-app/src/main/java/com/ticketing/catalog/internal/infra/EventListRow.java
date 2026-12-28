package com.ticketing.catalog.internal.infra;

import java.time.Instant;
import java.util.UUID;

/** One row of the list query: a DTO projection, not an entity (ADR-015). */
public record EventListRow(
    UUID eventId,
    String title,
    String category,
    UUID showId,
    Instant startsAt,
    String venueName,
    String city,
    String timezone,
    float relevance) {}
