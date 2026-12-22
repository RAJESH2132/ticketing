package com.ticketing.catalog.internal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.catalog.internal.domain.Event;
import com.ticketing.catalog.internal.domain.EventCategory;
import com.ticketing.support.PostgresIntegrationTest;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P1-T4 4b: the SECOND guard against lost updates, without HTTP. Two writers both pass the If-Match
 * check in the same moment; JPA {@code @Version} still rejects the second one at commit:
 *
 * <pre>UPDATE events SET ..., version = 1 WHERE id = ? AND version = 0   → 0 rows → exception</pre>
 */
class EventOptimisticLockIntegrationTest extends PostgresIntegrationTest {

  @Autowired EventRepository events;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcTemplate jdbc;

  private final Clock clock = Clock.systemUTC();

  @Test
  void should_rejectStaleWrite_when_anotherWriterCommittedAfterWeLoaded() {
    Event event = Event.create(UUID.randomUUID(), "Original", "x", EventCategory.MUSIC, clock);
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    tx.executeWithoutResult(status -> events.save(event));

    TransactionTemplate otherWriter = new TransactionTemplate(transactionManager);
    otherWriter.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    assertThatThrownBy(() ->
            tx.executeWithoutResult(status -> {
              Event mine = events.findById(event.getId()).orElseThrow(); // version 0
              // meanwhile someone else commits a change in their OWN transaction
              otherWriter.executeWithoutResult(other ->
                  jdbc.update(
                      "UPDATE events SET title = 'Theirs', version = version + 1" + " WHERE id = ?",
                      event.getId()));
              mine.updateDetails("Mine", "x", EventCategory.MUSIC, clock);
              // commit → flush → UPDATE ... WHERE version = 0 → 0 rows
            }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);

    // their change survived; ours was rejected instead of silently overwriting it
    assertThat(titleInDatabase(event.getId())).isEqualTo("Theirs");
  }

  @Test
  void should_raiseVersionByOne_when_eventChangesAndCommits() {
    Event event = Event.create(UUID.randomUUID(), "Original", "x", EventCategory.MUSIC, clock);
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    tx.executeWithoutResult(status -> events.save(event));

    tx.executeWithoutResult(status ->
        events
            .findById(event.getId())
            .orElseThrow()
            .updateDetails("Changed", "x", EventCategory.MUSIC, clock));

    // dirty checking: no save() call, yet the change and the version bump are written
    assertThat(versionInDatabase(event.getId())).isEqualTo(1L);
    assertThat(titleInDatabase(event.getId())).isEqualTo("Changed");
  }

  private String titleInDatabase(UUID id) {
    return jdbc.queryForObject("SELECT title FROM events WHERE id = ?", String.class, id);
  }

  private Long versionInDatabase(UUID id) {
    return jdbc.queryForObject("SELECT version FROM events WHERE id = ?", Long.class, id);
  }
}
