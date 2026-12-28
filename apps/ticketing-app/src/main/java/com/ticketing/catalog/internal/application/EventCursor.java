package com.ticketing.catalog.internal.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Where the previous page stopped: the last item's sort key and id, tagged with the sort (ADR-015).
 * Plain text "DATE|2027-01-02T10:00:00Z|id" or "RELEVANCE|0.0607927|id", sent as base64url so the
 * client treats it as an opaque token and never builds one itself.
 */
record EventCursor(EventSort sort, Instant startsAt, Float rank, UUID id) {
  private static final int PARTS = 3; // sort | key | id

  static EventCursor afterDate(Instant startsAt, UUID id) {
    return new EventCursor(EventSort.DATE, startsAt, null, id);
  }

  static EventCursor afterRank(float rank, UUID id) {
    return new EventCursor(EventSort.RELEVANCE, null, rank, id);
  }

  String encode() {
    String key = sort == EventSort.DATE ? startsAt.toString() : Float.toString(rank);
    String text = sort.name() + "|" + key + "|" + id;
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
  }

  /** Any problem (not base64, wrong shape, bad value, other sort) → 400, never 500. */
  static EventCursor decode(String cursor, EventSort expectedSort) {
    try {
      String text = new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
      String[] parts = text.split("\\|", -1);
      if (parts.length != PARTS) {
        throw invalid();
      }
      EventSort sort = EventSort.valueOf(parts[0]);
      if (sort != expectedSort) {
        throw invalid();
      }
      UUID id = UUID.fromString(parts[2]);
      return sort == EventSort.DATE
          ? afterDate(Instant.parse(parts[1]), id)
          : afterRank(Float.parseFloat(parts[1]), id);
    } catch (IllegalArgumentException | DateTimeException e) {
      throw invalid();
    }
  }

  private static EventListRequestInvalidException invalid() {
    return new EventListRequestInvalidException("cursor is invalid; start again without it.");
  }
}
