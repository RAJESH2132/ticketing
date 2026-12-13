package com.ticketing.identity.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class SessionNotFoundException extends ApiException {
  public SessionNotFoundException() {
    super(HttpStatus.NOT_FOUND, "NOT_FOUND", "Session not found.");
  }
}
