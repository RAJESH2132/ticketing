package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

/** A bad list parameter: limit, sort or cursor (ADR-015). Same code as all other bad input. */
public class EventListRequestInvalidException extends ApiException {
  public EventListRequestInvalidException(String message) {
    super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
  }
}
