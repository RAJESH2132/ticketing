package com.ticketing.booking.internal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Settings under ticketing.booking.*, checked at startup. */
@ConfigurationProperties("ticketing.booking")
@Validated
public record BookingProperties(
    @NotNull @DurationMin(minutes = 1) Duration holdTtl,
    @Min(1) @Max(10) int maxSeatsPerBooking,
    @NotNull Duration expiryScanInterval) {}
