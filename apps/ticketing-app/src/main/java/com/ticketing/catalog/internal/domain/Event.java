package com.ticketing.catalog.internal.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Something an organizer sells tickets for ("Coldplay Live"). Its status only changes through
 * publish() and cancel(), which enforce the state machine:
 *
 * <pre>
 * DRAFT ──publish()──► PUBLISHED
 *   │                      │
 *   └──cancel()──► CANCELLED ◄──cancel()──┘   (terminal)
 * </pre>
 */
@Entity
@Table(name = "events")
public class Event {

  @Id private UUID id;

  /** Id reference to identity's user: no @ManyToOne across modules (SPEC 0.6). */
  private UUID organizerId;

  private String title;
  private String description;

  @Enumerated(EnumType.STRING)
  private EventCategory category;

  @Enumerated(EnumType.STRING)
  private EventStatus status;

  /**
   * Optimistic lock. Hibernate adds "AND version = ?" to every UPDATE and raises the number by 1; 0
   * rows updated → someone else changed the row first → exception (lost update prevented).
   */
  @Version private long version;

  private Instant createdAt;
  private Instant updatedAt;

  /** For JPA only. */
  protected Event() {}

  public static Event create(
      UUID organizerId, String title, String description, EventCategory category, Clock clock) {
    Event event = new Event();
    event.id = UUID.randomUUID();
    event.organizerId = organizerId;
    event.title = title;
    event.description = description;
    event.category = category;
    event.status = EventStatus.DRAFT; // every event starts as a draft
    event.createdAt = Instant.now(clock);
    event.updatedAt = event.createdAt;
    return event;
  }

  /** DRAFT → PUBLISHED. Anything else is an illegal move. */
  public void publish(Clock clock) {
    if (status != EventStatus.DRAFT) {
      throw new IllegalEventStateException("Cannot publish an event that is " + status);
    }
    status = EventStatus.PUBLISHED;
    updatedAt = Instant.now(clock);
  }

  /** DRAFT or PUBLISHED → CANCELLED. Cancelling twice is an illegal move. */
  public void cancel(Clock clock) {
    if (status == EventStatus.CANCELLED) {
      throw new IllegalEventStateException("Cannot cancel an event that is " + status);
    }
    status = EventStatus.CANCELLED;
    updatedAt = Instant.now(clock);
  }

  /** Edit title, description, category. Allowed in DRAFT and PUBLISHED; the status stays. */
  public void updateDetails(String title, String description, EventCategory category, Clock clock) {
    if (status == EventStatus.CANCELLED) { // check first, change second
      throw new IllegalEventStateException("Cannot edit an event that is " + status);
    }
    this.title = title;
    this.description = description;
    this.category = category;
    this.updatedAt = Instant.now(clock);
  }

  /** Ownership check used by the service (organizer A may not touch organizer B's event). */
  public boolean isOwnedBy(UUID userId) {
    return organizerId.equals(userId);
  }

  /**
   * Anyone may see PUBLISHED and CANCELLED events; a DRAFT only its owner or an admin (ADR-013).
   */
  public boolean isPubliclyVisible() {
    return status != EventStatus.DRAFT;
  }

  /** Shows may be added to DRAFT and PUBLISHED events, never to a CANCELLED one (ADR-012). */
  public void ensureAcceptsShows() {
    if (status == EventStatus.CANCELLED) {
      throw new IllegalEventStateException("Cannot add shows to an event that is " + status);
    }
  }

  public UUID getId() {
    return id;
  }

  public UUID getOrganizerId() {
    return organizerId;
  }

  public String getTitle() {
    return title;
  }

  public String getDescription() {
    return description;
  }

  public EventCategory getCategory() {
    return category;
  }

  public EventStatus getStatus() {
    return status;
  }

  public long getVersion() {
    return version;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof Event event && id.equals(event.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
