package com.ticketing.booking;

import java.util.List;
import java.util.UUID;

/**
 * The seat map of one show, grouped section → row → seat (ADR-017). Part of the booking module's
 * public API: other modules may use it, so it uses only plain types (status as a String).
 */
public record SeatMap(UUID showId, List<Section> sections) {

  /** One section, e.g. "Stalls", with its rows in order. */
  public record Section(String name, List<Row> rows) {}

  /** One row, e.g. "A", with its seats in order. */
  public record Row(String label, List<Seat> seats) {}

  /** One seat: AVAILABLE, HELD or BOOKED, and its price in minor units (paise). */
  public record Seat(UUID seatId, int number, String status, long priceMinor) {}
}
