package com.ticketing.catalog.internal.infra;

import com.ticketing.catalog.internal.domain.Show;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ShowRepository extends JpaRepository<Show, UUID> {

  /** First page of an event's upcoming shows, each with its venue: ONE statement (ADR-016). */
  @Query(
      """
      SELECT new com.ticketing.catalog.internal.infra.EventShowRow(
          s.id, s.startsAt, s.endsAt, s.salesOpenAt, s.status, v.id, v.name, v.city, v.timezone)
      FROM Show s JOIN Venue v ON v.id = s.venueId
      WHERE s.eventId = :eventId AND s.startsAt >= :from
      ORDER BY s.startsAt, s.id
      """)
  List<EventShowRow> findUpcoming(UUID eventId, Instant from, Limit limit);

  /** Next page: keyset, strictly after the last show the client saw. */
  @Query(
      """
      SELECT new com.ticketing.catalog.internal.infra.EventShowRow(
          s.id, s.startsAt, s.endsAt, s.salesOpenAt, s.status, v.id, v.name, v.city, v.timezone)
      FROM Show s JOIN Venue v ON v.id = s.venueId
      WHERE s.eventId = :eventId AND s.startsAt >= :from
        AND (s.startsAt > :afterStartsAt OR (s.startsAt = :afterStartsAt AND s.id > :afterId))
      ORDER BY s.startsAt, s.id
      """)
  List<EventShowRow> findUpcomingAfter(
      UUID eventId, Instant from, Instant afterStartsAt, UUID afterId, Limit limit);

  /** The prices of ALL shows of a page in ONE statement, cheapest first (no 1 + N). */
  @Query(
      """
      SELECT new com.ticketing.catalog.internal.infra.ShowPriceRow(
          s.id, p.tier, p.priceMinor, p.currency)
      FROM Show s JOIN s.prices p
      WHERE s.id IN :showIds
      ORDER BY p.priceMinor, p.tier
      """)
  List<ShowPriceRow> findPrices(Collection<UUID> showIds);
}
