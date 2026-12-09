package com.ticketing.identity;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Break-it drill (P1-T1): how long does one bcrypt hash take at each cost? Prints only. */
class BcryptCostDrillTest {

  @Test
  void measureHashTimePerCost() {
    String password = "correct horse battery";
    for (int cost = 8; cost <= 14; cost++) {
      BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(cost);
      encoder.encode(password); // warm-up: the first call is slower (JIT compilation)

      long start = System.nanoTime();
      encoder.encode(password);
      long millis = (System.nanoTime() - start) / 1_000_000;

      System.out.printf("cost %2d -> %5d ms%n", cost, millis);
    }
  }
}
