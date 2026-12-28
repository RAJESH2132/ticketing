package com.ticketing.catalog.internal.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

record ShowCursor(Instant startsAt, UUID id) {
  private static final int PARTS = 2;

  String encode() {
    String text = startsAt + "|" + id;
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
  }

  static ShowCursor decode(String cursor) {
    try {
      String text = new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
      String[] parts = text.split("\\|", -1);
      if (parts.length != PARTS) {
        throw invalid();
      }
      return new ShowCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
    } catch (IllegalArgumentException | DateTimeException e) {
      throw invalid();
    }
  }

  private static EventListRequestInvalidException invalid() {
    return new EventListRequestInvalidException("cursor is invalid; start again without it.");
  }
}
