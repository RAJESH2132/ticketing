package com.ticketing.architecture.fixtures.internalaccess.orders;

import com.ticketing.architecture.fixtures.internalaccess.payments.internal.PaymentRepository;

public class OrderService {
  public void place() {
    new PaymentRepository().save(); // ✘ orders reaching into payments' internal package
  }
}
