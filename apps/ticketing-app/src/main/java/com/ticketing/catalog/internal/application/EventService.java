package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.Event;
import com.ticketing.catalog.internal.domain.IllegalEventStateException;
import com.ticketing.catalog.internal.infra.EventRepository;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Write use cases for events: create, update (If-Match), publish, cancel. */
@Service
public class EventService {
  private final EventRepository events;
  private final Clock clock;

  EventService(EventRepository events, Clock clock) {
    this.events = events;
    this.clock = clock;
  }

  @Transactional
  public EventView create(EventDetailsCommand command, UUID organizerId) {
    Event event =
        Event.create(
            organizerId, command.title(), command.description(), command.category(), clock);
    events.save(event);
    return EventView.from(event);
  }

  @Transactional
  public EventView update(
      UUID id, EventDetailsCommand command, Long expectedVersion, Caller caller) {
    Event event = loadForChange(id, caller); // 404 first
    if (expectedVersion == null) {
      throw new PreconditionRequiredException(); // 428
    }
    if (event.getVersion() != expectedVersion) {
      throw new EventVersionMismatchException(); // 412
    }
    try {
      event.updateDetails(command.title(), command.description(), command.category(), clock);
    } catch (IllegalEventStateException e) {
      throw new EventStateInvalidException(e.getMessage()); // 409
    }
    events.flush(); // send the UPDATE now
    return EventView.from(event);
  }

  @Transactional
  public EventView publish(UUID id, Caller caller) {
    Event event = loadForChange(id, caller);
    try {
      event.publish(clock);
    } catch (IllegalEventStateException e) {
      throw new EventStateInvalidException(e.getMessage());
    }
    events.flush();
    return EventView.from(event);
  }

  @Transactional
  public EventView cancel(UUID id, Caller caller) {
    Event event = loadForChange(id, caller);
    try {
      event.cancel(clock);
    } catch (IllegalEventStateException e) {
      throw new EventStateInvalidException(e.getMessage());
    }
    events.flush();
    return EventView.from(event);
  }

  /** Not found and not yours give the SAME answer (ADR-008). */
  private Event loadForChange(UUID id, Caller caller) {
    return events
        .findById(id)
        .filter(event -> caller.admin() || event.isOwnedBy(caller.userId()))
        .orElseThrow(EventNotFoundException::new);
  }
}
