package com.ticketing.catalog.internal.application;

import java.util.Locale;

/** The two orders of the public event list (ADR-015). */
public enum EventSort {
  DATE,
  RELEVANCE;

  /** Missing → DATE. "date" or "relevance", any case. Anything else → 400. */
  static EventSort parse(String value) {
    if (value == null || value.isBlank()) {
      return DATE;
    }
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "date" -> DATE;
      case "relevance" -> RELEVANCE;
      default -> throw new EventListRequestInvalidException("sort must be 'date' or 'relevance'.");
    };
  }
}
