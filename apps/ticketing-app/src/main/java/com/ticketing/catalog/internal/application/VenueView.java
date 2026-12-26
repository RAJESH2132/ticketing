package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.Venue;
import java.util.List;
import java.util.UUID;

public record VenueView(
    UUID id,
    String name,
    String city,
    String address,
    String timezone,
    int capacity,
    List<SectionView> sections) {
  public record SectionView(
      UUID id, String name, int rowCount, int seatsPerRow, PriceTier priceTier) {}

  /** Call only inside a transaction: it reads the lazy sections list. */
  static VenueView from(Venue venue) {
    List<SectionView> sections =
        venue.getSections().stream()
            .map(s ->
                new SectionView(
                    s.getId(), s.getName(), s.getRowCount(), s.getSeatsPerRow(), s.getPriceTier()))
            .toList();

    return new VenueView(
        venue.getId(),
        venue.getName(),
        venue.getCity(),
        venue.getAddress(),
        venue.getTimezone().getId(), // ZoneId → "Asia/Kolkata"
        venue.capacity(),
        sections);
  }
}
