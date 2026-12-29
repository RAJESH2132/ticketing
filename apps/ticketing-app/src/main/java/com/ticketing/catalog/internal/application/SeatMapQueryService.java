package com.ticketing.catalog.internal.application;

import com.ticketing.booking.SeatMapReader;
import com.ticketing.catalog.internal.infra.EventRepository;
import java.util.UUID;
import java.util.function.LongPredicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * GET /shows/{id}/seats (ADR-017). Catalog decides WHO may see the map; booking owns the seats.
 * Statements: (1) show + event, (2) version, (3) seats. A 304 stops after (2).
 */
@Service
public class SeatMapQueryService {
  private final EventRepository events;
  private final SeatMapReader seatMaps;

  SeatMapQueryService(EventRepository events, SeatMapReader seatMaps) {
    this.events = events;
    this.seatMaps = seatMaps;
  }

  /**
   * @param clientHasVersion asked with the current version; true means the client's copy is current
   *     (its If-None-Match matches), so the seats are not loaded
   */
  @Transactional(readOnly = true)
  public SeatMapResult get(UUID showId, Caller caller, LongPredicate clientHasVersion) {
    events
        .findByShowId(showId) // statement 1
        .filter(event -> EventVisibility.canSee(event, caller))
        .orElseThrow(ShowNotFoundException::new);
    // Version BEFORE seats: a booking in between gives newer seats with an older ETag (client
    // refetches later), never older seats with a newer ETag (ADR-017 4).
    long version = seatMaps.currentVersion(showId); // statement 2
    if (clientHasVersion.test(version)) {
      return new SeatMapResult(version, null); // 304: the big query never runs
    }
    return new SeatMapResult(version, seatMaps.read(showId)); // statement 3
  }
}
