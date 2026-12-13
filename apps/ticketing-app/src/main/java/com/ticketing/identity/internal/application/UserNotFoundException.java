package com.ticketing.identity.internal.application;

import com.ticketing.web.ApiException;
import org.springframework.http.HttpStatus;

public class UserNotFoundException extends ApiException {
  public UserNotFoundException() {
    super(HttpStatus.NOT_FOUND, "NOT_FOUND", "User not found.");
  }
}
