package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.EventListPage;
import com.ticketing.catalog.internal.application.EventListParams;
import com.ticketing.catalog.internal.application.EventQueryService;
import com.ticketing.catalog.internal.application.EventShowPage;
import com.ticketing.catalog.internal.application.EventView;
import com.ticketing.catalog.internal.domain.EventCategory;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

/**
 * Public reads of events. A separate class because EventController has a class-level @PreAuthorize
 * (organizers and admins only), which would block anonymous readers.
 */
@RestController
@RequestMapping("/api/v1/events")
class EventReadController {
  private final EventQueryService eventQueryService;

  EventReadController(EventQueryService eventQueryService) {
    this.eventQueryService = eventQueryService;
  }

  /**
   * authentication is null for anonymous callers. If-None-Match equal to the current ETag → 304
   * without a body, so the client reuses its copy.
   */
  @GetMapping("/{id}")
  ResponseEntity<EventView> get(
      @PathVariable UUID id, Authentication authentication, WebRequest request) {
    EventView view = eventQueryService.get(id, Callers.ofNullable(authentication));
    String etag = "\"" + view.version() + "\"";
    if (request.checkNotModified(etag)) { // compares with the request's If-None-Match
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
    }
    return ResponseEntity.ok().eTag(etag).body(view);
  }

  /**
   * The public list (ADR-015). Every parameter is optional. A wrong type (limit=abc, category=FOOD,
   * from=yesterday) becomes 400 in GlobalExceptionHandler; range, sort and cursor are checked in
   * the service.
   */
  @GetMapping
  EventListPage list(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) EventCategory category,
      @RequestParam(required = false) String city,
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(required = false) String sort,
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false) Integer limit) {
    return eventQueryService.list(
        new EventListParams(q, category, city, from, to, sort, cursor, limit));
  }

  /**
   * Upcoming shows of one event (ADR-016). Public, but a DRAFT event's shows only for its owner or
   * an admin (404 otherwise). The POST on the same path lives in ShowController (organizers only).
   */
  @GetMapping("/{id}/shows")
  EventShowPage shows(
      @PathVariable UUID id,
      Authentication authentication,
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false) Integer limit) {
    return eventQueryService.listShows(id, Callers.ofNullable(authentication), cursor, limit);
  }
}
