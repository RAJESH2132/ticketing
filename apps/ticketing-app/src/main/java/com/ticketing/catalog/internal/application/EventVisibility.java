package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.Event;

/**
 * Who may see an event and everything under it (ADR-013): PUBLISHED or CANCELLED → anyone; DRAFT →
 * its owner or an admin. One place, used by the event detail, its shows and the seat map.
 */
final class EventVisibility {
  private EventVisibility() {}

  /** caller is null for anonymous requests. */
  static boolean canSee(Event event, Caller caller) {
    return event.isPubliclyVisible()
        || (caller != null && (caller.admin() || event.isOwnedBy(caller.userId())));
  }
}
