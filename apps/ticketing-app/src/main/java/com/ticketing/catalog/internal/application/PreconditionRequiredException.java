package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class PreconditionRequiredException extends ApiException {
  public PreconditionRequiredException() {
    super(
        HttpStatus.PRECONDITION_REQUIRED,
        "PRECONDITION_REQUIRED",
        "Send an If-Match header with the event's ETag.");
  }
}
