package com.ticketing.catalog.internal.domain;

public class InvalidShowException extends RuntimeException {
  public InvalidShowException(String message) {
    super(message);
  }
}
