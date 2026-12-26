package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.infra.EventRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases for events (P1-T5). Writes stay in EventService. */
@Service
public class EventQueryService {
  private final EventRepository events;

  EventQueryService(EventRepository events) {
    this.events = events;
  }

  /**
   * One event for the public detail page. caller is null for anonymous requests. A DRAFT that the
   * caller may not see answers exactly like a missing id: 404 (ADR-013, like ADR-008).
   */
  @Transactional(readOnly = true)
  public EventView get(UUID id, Caller caller) {
    return events
        .findById(id)
        .filter(event ->
            event.isPubliclyVisible()
                || (caller != null && (caller.admin() || event.isOwnedBy(caller.userId()))))
        .map(EventView::from)
        .orElseThrow(EventNotFoundException::new);
  }
}
