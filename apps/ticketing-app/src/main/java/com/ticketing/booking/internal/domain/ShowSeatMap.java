package com.ticketing.booking.internal.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One row per show: the seat map's version (ADR-017). Every seat change bumps it in the same
 * transaction (P1-T7), so "same version" means "same seats" and the client may get a 304.
 */
@Entity
@Table(name = "show_seat_maps")
public class ShowSeatMap {

  /** The show's id; no separate id: one map per show. */
  @Id private UUID showId;

  /** NOT @Version: this is a change counter we bump on purpose, not a lock on this row. */
  private long version;

  private Instant createdAt;
  private Instant updatedAt;

  /** For JPA only. */
  protected ShowSeatMap() {}

  /** The map of a newly created show: version 0. */
  public static ShowSeatMap forNewShow(UUID showId, Instant now) {
    ShowSeatMap map = new ShowSeatMap();
    map.showId = showId;
    map.version = 0;
    map.createdAt = now;
    map.updatedAt = now;
    return map;
  }

  public UUID getShowId() {
    return showId;
  }

  public long getVersion() {
    return version;
  }
}
