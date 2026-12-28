package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.ShowStatus;
import com.ticketing.catalog.internal.infra.EventShowRow;
import com.ticketing.catalog.internal.infra.ShowPriceRow;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventShowItem(
    UUID showId,
    Instant startsAt,
    Instant endsAt,
    Instant salesOpenAt,
    ShowStatus status,
    Venue venue,
    List<Price> prices) {
  public record Venue(UUID id, String name, String city, String timezone) {}

  public record Price(PriceTier tier, long priceMinor, String currency) {
    static Price from(ShowPriceRow row) {
      return new Price(row.tier(), row.priceMinor(), row.currency());
    }
  }

  static EventShowItem from(EventShowRow row, List<Price> prices) {
    return new EventShowItem(
        row.showId(),
        row.startsAt(),
        row.endsAt(),
        row.salesOpenAt(),
        row.status(),
        new Venue(row.venueId(), row.venueName(), row.city(), row.timezone().getId()),
        prices);
  }
}
