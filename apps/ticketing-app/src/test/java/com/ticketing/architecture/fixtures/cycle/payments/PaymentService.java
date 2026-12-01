package com.ticketing.architecture.fixtures.cycle.payments;

import com.ticketing.architecture.fixtures.cycle.orders.OrderService;

/** ... and payments -> orders: a cycle. */
public class PaymentService {
  public void charge(OrderService origin) {}
}
