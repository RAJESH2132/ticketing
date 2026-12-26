package com.ticketing.catalog.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * P1-T4 4b: the event state machine as plain Java (SPEC 5.3: illegal transitions throw a domain
 * exception and are unit-tested).
 *
 * <pre>
 * DRAFT ──publish()──► PUBLISHED
 *   │                      │
 *   └──cancel()──► CANCELLED ◄──cancel()──┘   (terminal)
 * </pre>
 */
class EventTest {

  private static final Instant CREATED = Instant.parse("2026-12-21T10:00:00Z");
  private static final Instant LATER = Instant.parse("2026-12-21T11:00:00Z");
  private static final Clock CREATE_CLOCK = Clock.fixed(CREATED, ZoneOffset.UTC);
  private static final Clock LATER_CLOCK = Clock.fixed(LATER, ZoneOffset.UTC);
  private static final UUID ORGANIZER = UUID.randomUUID();

  private static Event draft() {
    return Event.create(
        ORGANIZER, "Coldplay Live", "Stadium tour", EventCategory.MUSIC, CREATE_CLOCK);
  }

  private static Event published() {
    Event event = draft();
    event.publish(CREATE_CLOCK);
    return event;
  }

  private static Event cancelled() {
    Event event = draft();
    event.cancel(CREATE_CLOCK);
    return event;
  }

  // ---------- creation ----------

  @Test
  void should_startAsDraftOwnedByOrganizer_when_created() {
    Event event = draft();

    assertThat(event.getId()).isNotNull();
    assertThat(event.getStatus()).isEqualTo(EventStatus.DRAFT);
    assertThat(event.getOrganizerId()).isEqualTo(ORGANIZER);
    assertThat(event.getTitle()).isEqualTo("Coldplay Live");
    assertThat(event.getCategory()).isEqualTo(EventCategory.MUSIC);
    assertThat(event.getCreatedAt()).isEqualTo(CREATED);
    assertThat(event.getUpdatedAt()).isEqualTo(CREATED);
  }

  @Test
  void should_knowItsOwner_when_askedWithUserIds() {
    Event event = draft();

    assertThat(event.isOwnedBy(ORGANIZER)).isTrue();
    assertThat(event.isOwnedBy(UUID.randomUUID())).isFalse();
  }

  // ---------- allowed transitions ----------

  @Test
  void should_becomePublished_when_draftIsPublished() {
    Event event = draft();

    event.publish(LATER_CLOCK);

    assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
    assertThat(event.getUpdatedAt()).isEqualTo(LATER);
  }

  @Test
  void should_becomeCancelled_when_draftIsCancelled() {
    Event event = draft();

    event.cancel(LATER_CLOCK);

    assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
    assertThat(event.getUpdatedAt()).isEqualTo(LATER);
  }

  @Test
  void should_becomeCancelled_when_publishedIsCancelled() {
    Event event = published();

    event.cancel(LATER_CLOCK);

    assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
  }

  // ---------- illegal transitions: domain exception, state unchanged ----------

  @Test
  void should_reject_when_publishedIsPublishedAgain() {
    Event event = published();

    assertThatThrownBy(() -> event.publish(LATER_CLOCK))
        .isInstanceOf(IllegalEventStateException.class)
        .hasMessageContaining("PUBLISHED");
    assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED);
  }

  @Test
  void should_reject_when_cancelledIsPublished() {
    Event event = cancelled();

    assertThatThrownBy(() -> event.publish(LATER_CLOCK))
        .isInstanceOf(IllegalEventStateException.class)
        .hasMessageContaining("CANCELLED");
    assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
  }

  @Test
  void should_reject_when_cancelledIsCancelledAgain() {
    Event event = cancelled();

    assertThatThrownBy(() -> event.cancel(LATER_CLOCK))
        .isInstanceOf(IllegalEventStateException.class);
    assertThat(event.getStatus()).isEqualTo(EventStatus.CANCELLED);
  }

  // ---------- editing details ----------

  @Test
  void should_changeDetails_when_draftIsEdited() {
    Event event = draft();

    event.updateDetails("Coldplay Live 2027", "New dates", EventCategory.MUSIC, LATER_CLOCK);

    assertThat(event.getTitle()).isEqualTo("Coldplay Live 2027");
    assertThat(event.getDescription()).isEqualTo("New dates");
    assertThat(event.getUpdatedAt()).isEqualTo(LATER);
  }

  @Test
  void should_changeDetails_when_publishedIsEdited() {
    Event event = published();

    event.updateDetails("Fixed typo", "Stadium tour", EventCategory.MUSIC, LATER_CLOCK);

    assertThat(event.getTitle()).isEqualTo("Fixed typo");
    assertThat(event.getStatus()).isEqualTo(EventStatus.PUBLISHED); // editing keeps the status
  }

  @Test
  void should_rejectEdit_when_eventIsCancelled() {
    Event event = cancelled();

    assertThatThrownBy(() -> event.updateDetails("New", "New", EventCategory.COMEDY, LATER_CLOCK))
        .isInstanceOf(IllegalEventStateException.class);
    assertThat(event.getTitle()).isEqualTo("Coldplay Live"); // nothing half-changed
  }

  // ---------- P1-T4 4c: may shows be added? (ADR-012) ----------

  @Test
  void should_acceptShows_when_eventIsDraftOrPublished() {
    assertThatCode(() -> draft().ensureAcceptsShows()).doesNotThrowAnyException();
    assertThatCode(() -> published().ensureAcceptsShows()).doesNotThrowAnyException();
  }

  @Test
  void should_refuseShows_when_eventIsCancelled() {
    assertThatThrownBy(() -> cancelled().ensureAcceptsShows())
        .isInstanceOf(IllegalEventStateException.class)
        .hasMessageContaining("CANCELLED");
  }

  @Test
  void should_notBeEqual_when_twoEventsHaveDifferentIds() {
    Event first = draft();

    assertThat(first).isEqualTo(first).isNotEqualTo(draft());
  }
}
