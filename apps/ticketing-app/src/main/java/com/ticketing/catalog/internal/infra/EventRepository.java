package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.Event;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EventRepository extends JpaRepository<Event, UUID> {

  /** The event a show belongs to, in ONE query (show joined to its event); empty if no show. */
  @Query("SELECT e FROM Show s JOIN Event e ON e.id = s.eventId WHERE s.id = :showId")
  Optional<Event> findByShowId(UUID showId);
}
