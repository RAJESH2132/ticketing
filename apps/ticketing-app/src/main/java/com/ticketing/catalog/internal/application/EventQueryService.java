package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.Event;
import com.ticketing.catalog.internal.infra.EventListCriteria;
import com.ticketing.catalog.internal.infra.EventListRepository;
import com.ticketing.catalog.internal.infra.EventListRow;
import com.ticketing.catalog.internal.infra.EventRepository;
import com.ticketing.catalog.internal.infra.EventShowRow;
import com.ticketing.catalog.internal.infra.ShowPriceRow;
import com.ticketing.catalog.internal.infra.ShowRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases for events (P1-T5). Writes stay in EventService. */
@Service
public class EventQueryService {
  static final int DEFAULT_LIMIT = 20;
  static final int MAX_LIMIT = 50;

  private final EventRepository events;
  private final EventListRepository eventLists;
  private final ShowRepository showRepository;

  EventQueryService(
      EventRepository events, EventListRepository eventLists, ShowRepository showRepository) {
    this.events = events;
    this.eventLists = eventLists;
    this.showRepository = showRepository;
  }

  /**
   * One event for the public detail page. caller is null for anonymous requests. A DRAFT that the
   * caller may not see answers exactly like a missing id: 404 (ADR-013, like ADR-008).
   */
  @Transactional(readOnly = true)
  public EventView get(UUID id, Caller caller) {
    return EventView.from(visibleEvent(id, caller));
  }

  /**
   * Upcoming shows of one event, every status, soonest first (ADR-016). Same visibility as get(): a
   * DRAFT the caller may not see is 404. Three statements whatever the limit: the event, the shows
   * with their venues, the prices of the whole page.
   */
  @Transactional(readOnly = true)
  public EventShowPage listShows(UUID eventId, Caller caller, String cursor, Integer limit) {
    int checkedLimit = checkedLimit(limit);
    ShowCursor after = cursor == null ? null : ShowCursor.decode(cursor);
    visibleEvent(eventId, caller); // statement 1, or 404

    Instant now = Instant.now();
    Limit fetch = Limit.of(checkedLimit + 1); // one extra row = "there is a next page"
    List<EventShowRow> rows = // statement 2
        after == null
            ? showRepository.findUpcoming(eventId, now, fetch)
            : showRepository.findUpcomingAfter(eventId, now, after.startsAt(), after.id(), fetch);

    boolean hasMore = rows.size() > checkedLimit;
    List<EventShowRow> page = hasMore ? rows.subList(0, checkedLimit) : rows;
    Map<UUID, List<EventShowItem.Price>> prices = pricesOf(page); // statement 3
    String nextCursor =
        hasMore
            ? new ShowCursor(page.getLast().startsAt(), page.getLast().showId()).encode()
            : null;
    return new EventShowPage(
        page.stream()
            .map(row -> EventShowItem.from(row, prices.getOrDefault(row.showId(), List.of())))
            .toList(),
        nextCursor);
  }

  /** The public list: one page, one SQL statement (ADR-015). */
  @Transactional(readOnly = true)
  public EventListPage list(EventListParams params) {
    int limit = checkedLimit(params.limit());
    String q = blankToNull(params.q());
    EventSort sort = EventSort.parse(params.sort());
    if (sort == EventSort.RELEVANCE && q == null) {
      throw new EventListRequestInvalidException("sort=relevance needs q.");
    }
    EventCursor after = params.cursor() == null ? null : EventCursor.decode(params.cursor(), sort);
    Instant now = Instant.now();
    Instant from = params.from() == null || params.from().isBefore(now) ? now : params.from();

    List<EventListRow> rows =
        eventLists.find(
            new EventListCriteria(
                q,
                params.category(),
                blankToNull(params.city()),
                from,
                params.to(),
                sort == EventSort.RELEVANCE,
                after == null ? null : after.startsAt(),
                after == null ? null : after.rank(),
                after == null ? null : after.id(),
                limit + 1)); // one extra row = "there is a next page"

    boolean hasMore = rows.size() > limit;
    List<EventListRow> page = hasMore ? rows.subList(0, limit) : rows;
    String nextCursor = hasMore ? cursorAfter(page.getLast(), sort).encode() : null;
    return new EventListPage(page.stream().map(EventListItem::from).toList(), nextCursor);
  }

  /** The event if this caller may see it (ADR-013), else 404 exactly like an unknown id. */
  private Event visibleEvent(UUID id, Caller caller) {
    return events
        .findById(id)
        .filter(event ->
            event.isPubliclyVisible()
                || (caller != null && (caller.admin() || event.isOwnedBy(caller.userId()))))
        .orElseThrow(EventNotFoundException::new);
  }

  /**
   * Prices of every show on the page in ONE query, grouped by show; order kept (cheapest first).
   */
  private Map<UUID, List<EventShowItem.Price>> pricesOf(List<EventShowRow> page) {
    if (page.isEmpty()) {
      return Map.of(); // nothing to price: skip the query
    }
    List<UUID> showIds = page.stream().map(EventShowRow::showId).toList();
    return showRepository.findPrices(showIds).stream()
        .collect(
            Collectors.groupingBy(
                ShowPriceRow::showId,
                Collectors.mapping(EventShowItem.Price::from, Collectors.toList())));
  }

  private static int checkedLimit(Integer limit) {
    if (limit == null) {
      return DEFAULT_LIMIT;
    }
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new EventListRequestInvalidException("limit must be between 1 and " + MAX_LIMIT + ".");
    }
    return limit;
  }

  private static EventCursor cursorAfter(EventListRow last, EventSort sort) {
    return sort == EventSort.DATE
        ? EventCursor.afterDate(last.startsAt(), last.eventId())
        : EventCursor.afterRank(last.relevance(), last.eventId());
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }
}
