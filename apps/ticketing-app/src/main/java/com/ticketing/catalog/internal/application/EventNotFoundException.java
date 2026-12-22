package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class EventNotFoundException extends ApiException {
  public EventNotFoundException() {
    super(HttpStatus.NOT_FOUND, "NOT_FOUND", "Event not found.");
  }
}
