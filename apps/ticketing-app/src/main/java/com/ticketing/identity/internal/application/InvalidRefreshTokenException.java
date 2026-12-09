package com.ticketing.identity.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class InvalidRefreshTokenException extends ApiException {
  public InvalidRefreshTokenException() {
    super(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Please log in again.");
  }
}
