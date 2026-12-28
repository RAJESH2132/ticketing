package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.ShowStatus;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

public record EventShowRow(
    UUID showId,
    Instant startsAt,
    Instant endsAt,
    Instant salesOpenAt,
    ShowStatus status,
    UUID venueId,
    String venueName,
    String city,
    ZoneId timezone) {}
