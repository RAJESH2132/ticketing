package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.booking.internal.BookingProperties;
import com.ticketing.config.FixedClockTestConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Starts the real application under the `test` profile. */
@SpringBootTest
@ActiveProfiles("test")
class TicketingApplicationTest {

  @Autowired BookingProperties booking;

  @Autowired Clock clock;

  @Test
  void should_bindBookingDefaultsFromApplicationYml_when_appStarts() {
    assertThat(booking.holdTtl()).isEqualTo(Duration.ofMinutes(10));
    assertThat(booking.maxSeatsPerBooking()).isEqualTo(6);
    assertThat(booking.expiryScanInterval()).isEqualTo(Duration.ofSeconds(15));
  }

  @Test
  void should_useFrozenUtcClock_when_profileIsTest() {
    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    assertThat(Instant.now(clock)).isEqualTo(FixedClockTestConfig.NOW);
  }
}
