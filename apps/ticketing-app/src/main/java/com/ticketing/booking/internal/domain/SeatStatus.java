package com.ticketing.booking.internal.domain;

/** A seat's life: AVAILABLE → HELD (in a booking) → BOOKED (paid). HELD/BOOKED arrive in P1-T7. */
public enum SeatStatus {
  AVAILABLE,
  HELD,
  BOOKED
}
