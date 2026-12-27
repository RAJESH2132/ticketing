package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.infra.EventListCriteria;
import com.ticketing.catalog.internal.infra.EventListRepository;
import com.ticketing.catalog.internal.infra.EventListRow;
import com.ticketing.catalog.internal.infra.EventRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read use cases for events (P1-T5). Writes stay in EventService. */
@Service
public class EventQueryService {
  static final int DEFAULT_LIMIT = 20;
  static final int MAX_LIMIT = 50;

  private final EventRepository events;
  private final EventListRepository eventLists;

  EventQueryService(EventRepository events, EventListRepository eventLists) {
    this.events = events;
    this.eventLists = eventLists;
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
