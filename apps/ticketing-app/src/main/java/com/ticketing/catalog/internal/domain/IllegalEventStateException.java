package com.ticketing.catalog.internal.domain;

public class IllegalEventStateException extends RuntimeException {
  public IllegalEventStateException(String message) {
    super(message);
  }
}
