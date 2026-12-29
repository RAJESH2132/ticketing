package com.ticketing.booking.internal.application;

import com.ticketing.booking.internal.domain.SeatStatus;
import java.util.UUID;

/** One seat as the seat-map query returns it: a flat row, before grouping (DTO projection). */
public record SeatMapRow(
    UUID seatId,
    String sectionName,
    String rowLabel,
    int seatNumber,
    SeatStatus status,
    long priceMinor) {}
