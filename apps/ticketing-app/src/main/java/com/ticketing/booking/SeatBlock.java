package com.ticketing.booking;

/**
 * One section's seats, as the catalog hands them to booking: rows x seats, all at one price. Lives
 * in booking (not catalog) so that booking never imports catalog types (ADR-009).
 */
public record SeatBlock(String sectionName, int rowCount, int seatsPerRow, long priceMinor) {}
