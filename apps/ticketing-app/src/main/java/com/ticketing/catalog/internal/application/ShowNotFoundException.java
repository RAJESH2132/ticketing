package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

/** Unknown show, or a show of an event this caller may not see: the same 404 (ADR-017 3). */
public class ShowNotFoundException extends ApiException {
  public ShowNotFoundException() {
    super(HttpStatus.NOT_FOUND, "NOT_FOUND", "Show not found.");
  }
}
