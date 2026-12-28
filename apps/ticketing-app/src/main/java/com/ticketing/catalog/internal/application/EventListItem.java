package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.EventCategory;
import com.ticketing.catalog.internal.infra.EventListRow;
import java.time.Instant;
import java.util.UUID;

/** One card in the public list: the event plus its soonest matching show (ADR-015). */
public record EventListItem(UUID id, String title, EventCategory category, NextShow nextShow) {

  public record NextShow(
      UUID showId, Instant startsAt, String venueName, String city, String timezone) {}

  static EventListItem from(EventListRow row) {
    return new EventListItem(
        row.eventId(),
        row.title(),
        EventCategory.valueOf(row.category()),
        new NextShow(row.showId(), row.startsAt(), row.venueName(), row.city(), row.timezone()));
  }
}
