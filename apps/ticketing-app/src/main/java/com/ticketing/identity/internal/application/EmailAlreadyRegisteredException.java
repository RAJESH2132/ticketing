package com.ticketing.identity.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class EmailAlreadyRegisteredException extends ApiException {
  public EmailAlreadyRegisteredException() {
    super(HttpStatus.CONFLICT, "EMAIL_TAKEN", "This email is already registered.");
  }
}
