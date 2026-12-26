package com.ticketing.booking;

import java.util.List;
import java.util.UUID;

/** The booking module's door for creating a show's seats (ADR-009). */
public interface SeatInventory {

  /**
   * Creates every seat of a show (AVAILABLE, priced per block). Must run inside the caller's
   * transaction, so the show and its seats commit or roll back together.
   *
   * @return how many seats were created
   */
  int generateSeats(UUID showId, List<SeatBlock> blocks);
}
