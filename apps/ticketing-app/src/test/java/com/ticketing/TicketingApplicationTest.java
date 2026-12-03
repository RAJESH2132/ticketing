package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.booking.internal.BookingProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Starts the real application under the `test` profile. */
@SpringBootTest
@ActiveProfiles("test")
class TicketingApplicationTest {

  @Autowired BookingProperties booking;

  @Test
  void should_bindBookingDefaultsFromApplicationYml_when_appStarts() {
    assertThat(booking.holdTtl()).isEqualTo(Duration.ofMinutes(10));
    assertThat(booking.maxSeatsPerBooking()).isEqualTo(6);
    assertThat(booking.expiryScanInterval()).isEqualTo(Duration.ofSeconds(15));
  }
}
