package com.ticketing.architecture.fixtures.compliant.orders;

import com.ticketing.architecture.fixtures.compliant.payments.PaymentFacade;

/** Other module using only the public API: allowed. */
public class OrderService {
  private final PaymentFacade payments;

  public OrderService(PaymentFacade payments) {
    this.payments = payments;
  }

  public void place() {
    payments.charge(100);
  }
}
