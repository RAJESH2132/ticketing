package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.ShowPrice;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ScheduleShowCommand(
    UUID venueId, Instant startsAt, Instant endsAt, Instant salesOpenAt, List<ShowPrice> prices) {}
