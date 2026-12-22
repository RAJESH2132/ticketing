package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.Caller;
import com.ticketing.catalog.internal.application.EventService;
import com.ticketing.catalog.internal.application.EventView;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/events")
@PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')") // applies to every method in this class
class EventController {
  private final EventService eventService;

  EventController(EventService eventService) {
    this.eventService = eventService;
  }

  @PostMapping
  ResponseEntity<EventView> create(
      @Valid @RequestBody EventRequest request, @AuthenticationPrincipal Jwt jwt) {
    UUID organizerId = UUID.fromString(jwt.getSubject());
    EventView view = eventService.create(request.toCommand(), organizerId);
    return ResponseEntity.created(URI.create("/api/v1/events/" + view.id()))
        .eTag(etag(view))
        .body(view);
  }

  @PutMapping("/{id}")
  ResponseEntity<EventView> update(
      @PathVariable UUID id,
      @Valid @RequestBody EventRequest request,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      Authentication authentication) {
    EventView view =
        eventService.update(id, request.toCommand(), parseIfMatch(ifMatch), caller(authentication));
    return withEtag(view);
  }

  @PostMapping("/{id}/publish")
  ResponseEntity<EventView> publish(@PathVariable UUID id, Authentication authentication) {
    return withEtag(eventService.publish(id, caller(authentication)));
  }

  @PostMapping("/{id}/cancel")
  ResponseEntity<EventView> cancel(@PathVariable UUID id, Authentication authentication) {
    return withEtag(eventService.cancel(id, caller(authentication)));
  }

  // ---------- helpers ----------

  /** 200 with the new version as a strong ETag: "4". */
  private static ResponseEntity<EventView> withEtag(EventView view) {
    return ResponseEntity.ok().eTag(etag(view)).body(view);
  }

  private static String etag(EventView view) {
    return "\"" + view.version() + "\"";
  }

  /** Who is calling: user id from the signed token, admin from its roles. */
  private static Caller caller(Authentication authentication) {
    Jwt jwt = (Jwt) authentication.getPrincipal();
    boolean admin =
        authentication.getAuthorities().stream()
            .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    return new Caller(UUID.fromString(jwt.getSubject()), admin);
  }

  /**
   * If-Match "3" → 3. Missing → null (service answers 428). Anything else → -1, a version that
   * never exists, so the service answers 412 (after its 404 check, keeping the order).
   */
  static Long parseIfMatch(String header) {
    if (header == null) {
      return null;
    }
    String value = header.trim();
    if (value.length() > 2 && value.startsWith("\"") && value.endsWith("\"")) {
      try {
        return Long.parseLong(value.substring(1, value.length() - 1));
      } catch (NumberFormatException e) {
        return -1L;
      }
    }
    return -1L;
  }
}
