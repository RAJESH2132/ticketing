package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.ShowService;
import com.ticketing.catalog.internal.application.ShowView;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Shows of an event. Listing them comes with the read side (P1-T5, ADR-012). */
@RestController
@RequestMapping("/api/v1/events/{eventId}/shows")
@PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')")
class ShowController {
  private final ShowService showService;

  ShowController(ShowService showService) {
    this.showService = showService;
  }

  @PostMapping
  ResponseEntity<ShowView> schedule(
      @PathVariable UUID eventId,
      @Valid @RequestBody ScheduleShowRequest request,
      Authentication authentication) {
    ShowView view = showService.schedule(eventId, request.toCommand(), Callers.of(authentication));
    return ResponseEntity.created(URI.create("/api/v1/shows/" + view.id())).body(view);
  }
}
