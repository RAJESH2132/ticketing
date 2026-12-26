package com.ticketing.catalog.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

/** A show rule was broken (times, prices, tiers). Same code as other bad input. */
public class ShowRequestInvalidException extends ApiException {
  public ShowRequestInvalidException(String message) {
    super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message);
  }
}
