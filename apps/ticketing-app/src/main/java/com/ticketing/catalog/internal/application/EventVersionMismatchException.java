package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class EventVersionMismatchException extends ApiException {
  public EventVersionMismatchException() {
    super(
        HttpStatus.PRECONDITION_FAILED,
        "CONFLICT_VERSION",
        "The event was changed by someone else. Reload it and try again.");
  }
}
