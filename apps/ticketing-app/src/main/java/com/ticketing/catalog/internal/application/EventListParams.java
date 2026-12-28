package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.EventCategory;
import java.time.Instant;

/** The raw query parameters of GET /events; null = not given. The service checks them. */
public record EventListParams(
    String q,
    EventCategory category,
    String city,
    Instant from,
    Instant to,
    String sort,
    String cursor,
    Integer limit) {}
