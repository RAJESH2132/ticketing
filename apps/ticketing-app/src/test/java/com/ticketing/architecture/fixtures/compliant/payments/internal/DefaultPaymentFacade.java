package com.ticketing.architecture.fixtures.compliant.payments.internal;

import com.ticketing.architecture.fixtures.compliant.payments.PaymentFacade;

/** Same module (payments) using its own internal class: allowed. */
public class DefaultPaymentFacade implements PaymentFacade {
  private final PaymentRepository repository = new PaymentRepository();

  @Override
  public void charge(long amountMinor) {
    repository.save(amountMinor);
  }
}
