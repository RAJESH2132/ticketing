package com.ticketing.booking.internal.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

/**
 * One physical seat of one show: the thing people book. Owned by the booking module (SPEC 5.1).
 * hold_booking_id / hold_expires_at are not mapped yet; P1-T7 adds them.
 */
@Entity
@Table(name = "show_seats")
public class ShowSeat {

  @Id private UUID id;

  /** Id reference to catalog's show: no @ManyToOne and no FK across modules (SPEC 0.6). */
  private UUID showId;

  private String sectionName;
  private String rowLabel;
  private int seatNumber;

  /** Copied from the tier price when the show is created, so booking never asks catalog. */
  private long priceMinor;

  @Enumerated(EnumType.STRING)
  private SeatStatus status;

  /** Optimistic lock: one of the strategies of the P1-T7 concurrency ladder. */
  @Version private long version;

  /** For JPA only. */
  protected ShowSeat() {}

  /** A new seat, free to book. The id is made here, in Java, so inserts can be batched. */
  public static ShowSeat available(
      UUID showId, String sectionName, String rowLabel, int seatNumber, long priceMinor) {
    ShowSeat seat = new ShowSeat();
    seat.id = UUID.randomUUID();
    seat.showId = showId;
    seat.sectionName = sectionName;
    seat.rowLabel = rowLabel;
    seat.seatNumber = seatNumber;
    seat.priceMinor = priceMinor;
    seat.status = SeatStatus.AVAILABLE;
    return seat;
  }

  public UUID getId() {
    return id;
  }

  public UUID getShowId() {
    return showId;
  }

  public String getSectionName() {
    return sectionName;
  }

  public String getRowLabel() {
    return rowLabel;
  }

  public int getSeatNumber() {
    return seatNumber;
  }

  public long getPriceMinor() {
    return priceMinor;
  }

  public SeatStatus getStatus() {
    return status;
  }

  public long getVersion() {
    return version;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof ShowSeat seat && id.equals(seat.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
