package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class EventStateInvalidException extends ApiException {
  public EventStateInvalidException(String message) {
    super(HttpStatus.CONFLICT, "EVENT_STATE_INVALID", message);
  }
}
