package com.ticketing.architecture.fixtures.compliant.payments;

/** The payments module's public API: other modules may use this. */
public interface PaymentFacade {
  void charge(long amountMinor);
}
