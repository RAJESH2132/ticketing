package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.EventCategory;
import java.time.Instant;
import java.util.UUID;

/**
 * Checked, ready-to-run search for the list query. null = filter not used. afterId null = first
 * page. fetchSize = limit + 1, so one extra row tells us a next page exists.
 */
public record EventListCriteria(
    String q,
    EventCategory category,
    String city,
    Instant from,
    Instant to,
    boolean byRelevance,
    Instant afterStartsAt,
    Float afterRank,
    UUID afterId,
    int fetchSize) {}
