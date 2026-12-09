package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.booking.internal.BookingProperties;
import com.ticketing.support.PostgresIntegrationTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Starts the whole real application (`it` profile, shared Testcontainers Postgres). */
class TicketingApplicationTest extends PostgresIntegrationTest {

  @Autowired BookingProperties booking;

  @Test
  void should_bindBookingDefaultsFromApplicationYml_when_appStarts() {
    assertThat(booking.holdTtl()).isEqualTo(Duration.ofMinutes(10));
    assertThat(booking.maxSeatsPerBooking()).isEqualTo(6);
    assertThat(booking.expiryScanInterval()).isEqualTo(Duration.ofSeconds(15));
  }
}
