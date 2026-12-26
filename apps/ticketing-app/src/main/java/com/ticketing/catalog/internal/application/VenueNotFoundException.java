package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

/** The venueId in the BODY does not exist: 400, not 404 (the URL itself is fine, ADR-012). */
public class VenueNotFoundException extends ApiException {
  public VenueNotFoundException() {
    super(HttpStatus.BAD_REQUEST, "VENUE_NOT_FOUND", "Venue not found.");
  }
}
