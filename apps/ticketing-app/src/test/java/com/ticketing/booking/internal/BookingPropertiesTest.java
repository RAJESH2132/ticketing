package com.ticketing.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Binds {@code ticketing.booking.*} in a tiny Spring context (no web server, no database), so each
 * test starts in milliseconds and proves one rule about the configuration.
 */
class BookingPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(EnableBookingProperties.class);

  @EnableConfigurationProperties(BookingProperties.class)
  static class EnableBookingProperties {}

  @Test
  void should_bindTypedValues_when_allPropertiesAreValid() {
    runner
        .withPropertyValues(
            "ticketing.booking.hold-ttl=10m",
            "ticketing.booking.max-seats-per-booking=6",
            "ticketing.booking.expiry-scan-interval=15s")
        .run(context -> {
          assertThat(context).hasNotFailed();
          BookingProperties booking = context.getBean(BookingProperties.class);
          assertThat(booking.holdTtl()).isEqualTo(Duration.ofMinutes(10));
          assertThat(booking.maxSeatsPerBooking()).isEqualTo(7);
          assertThat(booking.expiryScanInterval()).isEqualTo(Duration.ofSeconds(15));
        });
  }

  @Test
  void should_failStartup_when_holdTtlIsMissing() {
    runner
        .withPropertyValues(
            "ticketing.booking.max-seats-per-booking=6",
            "ticketing.booking.expiry-scan-interval=15s")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).hasStackTraceContaining("holdTtl");
        });
  }

  @Test
  void should_failStartup_when_maxSeatsPerBookingIsOutOfRange() {
    runner
        .withPropertyValues(
            "ticketing.booking.hold-ttl=10m",
            "ticketing.booking.max-seats-per-booking=50",
            "ticketing.booking.expiry-scan-interval=15s")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).hasStackTraceContaining("maxSeatsPerBooking");
        });
  }

  @Test
  void should_failStartup_when_holdTtlIsTooShort() {
    runner
        .withPropertyValues(
            "ticketing.booking.hold-ttl=10",
            "ticketing.booking.max-seats-per-booking=6",
            "ticketing.booking.expiry-scan-interval=15s")
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).hasStackTraceContaining("holdTtl");
        });
  }
}
