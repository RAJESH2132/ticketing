package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.Show;
import com.ticketing.catalog.internal.domain.ShowStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A created show for the API: its prices and how many seats were made, not the seats. */
public record ShowView(
    UUID id,
    UUID eventId,
    UUID venueId,
    Instant startsAt,
    Instant endsAt,
    Instant salesOpenAt,
    ShowStatus status,
    String timezone,
    List<Price> prices,
    int seatCount) {

  public record Price(PriceTier tier, long priceMinor, String currency) {}

  /** timezone: the venue's, so clients can show local times (SPEC 5.1 rule 6). */
  static ShowView from(Show show, String timezone, int seatCount) {
    List<Price> prices =
        show.getPrices().stream()
            .map(p -> new Price(p.tier(), p.priceMinor(), p.currency()))
            .toList();
    return new ShowView(
        show.getId(),
        show.getEventId(),
        show.getVenueId(),
        show.getStartsAt(),
        show.getEndsAt(),
        show.getSalesOpenAt(),
        show.getStatus(),
        timezone,
        prices,
        seatCount);
  }
}
