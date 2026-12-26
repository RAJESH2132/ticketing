package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.PriceTier;
import java.time.ZoneId;
import java.util.List;

public record CreateVenueCommand(
    String name, String city, String address, ZoneId timezone, List<Section> sections) {
  public record Section(String name, int rowCount, int seatsPerRow, PriceTier priceTier) {}
}
