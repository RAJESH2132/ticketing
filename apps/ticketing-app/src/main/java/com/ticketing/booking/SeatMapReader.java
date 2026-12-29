package com.ticketing.booking;

import java.util.UUID;

/** The booking module's door for reading a show's seat map (ADR-017). Read-only. */
public interface SeatMapReader {

  /**
   * The show's seat-map version: +1 on every seat change. 0 if the show has no seat map (catalog
   * seed data). One small query; used as the ETag before deciding to load the seats.
   */
  long currentVersion(UUID showId);

  /** Every seat of the show in ONE query, grouped section → row → seat. Empty if none. */
  SeatMap read(UUID showId);
}
