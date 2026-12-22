package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.EventDetailsCommand;
import com.ticketing.catalog.internal.domain.EventCategory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * JSON body of POST and PUT /api/v1/events. No id, status or organizerId on purpose: the server
 * decides those, and Jackson ignores them if a client sends them (SPEC 7.4).
 */
public record EventRequest(
    @NotBlank @Size(max = 200) String title,
    @NotBlank @Size(max = 5000) String description,
    @NotNull EventCategory category) {
  EventDetailsCommand toCommand() {
    return new EventDetailsCommand(title, description, category);
  }
}
