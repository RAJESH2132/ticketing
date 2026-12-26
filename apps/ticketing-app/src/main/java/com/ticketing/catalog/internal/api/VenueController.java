package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.VenueService;
import com.ticketing.catalog.internal.application.VenueView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/venues")
class VenueController {
  private final VenueService venueService;

  VenueController(VenueService venueService) {
    this.venueService = venueService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')")
  VenueView create(@Valid @RequestBody CreateVenueRequest request) {
    return venueService.create(request.toCommand());
  }

  @GetMapping
  VenuePageResponse list() {
    return new VenuePageResponse(venueService.list(), null);
  }
}
