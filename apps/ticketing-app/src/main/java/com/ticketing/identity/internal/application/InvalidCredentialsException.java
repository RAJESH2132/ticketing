package com.ticketing.identity.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class InvalidCredentialsException extends ApiException {
  public InvalidCredentialsException() {
    super(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Email or password is incorrect.");
  }
}
