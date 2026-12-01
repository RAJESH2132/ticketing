package com.ticketing.architecture.fixtures.cycle.orders;

import com.ticketing.architecture.fixtures.cycle.payments.PaymentService;

/** orders -> payments ... */
public class OrderService {
  public void place(PaymentService payments) {
    payments.charge(this);
  }
}
