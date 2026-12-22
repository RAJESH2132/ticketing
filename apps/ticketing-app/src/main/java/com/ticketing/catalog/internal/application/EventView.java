package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.Event;
import com.ticketing.catalog.internal.domain.EventCategory;
import com.ticketing.catalog.internal.domain.EventStatus;
import java.util.UUID;

public record EventView(
    UUID id,
    UUID organizerId,
    String title,
    String description,
    EventCategory category,
    EventStatus status,
    long version) {
  static EventView from(Event event) {
    return new EventView(
        event.getId(),
        event.getOrganizerId(),
        event.getTitle(),
        event.getDescription(),
        event.getCategory(),
        event.getStatus(),
        event.getVersion());
  }
}
