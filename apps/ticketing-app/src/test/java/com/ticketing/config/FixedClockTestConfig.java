package com.ticketing.config;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Test sources only: under the `test` profile the app gets a frozen clock (SPEC 4.1 "fixed Clock"),
 * so time-based behaviour is the same on every run. Never part of the production jar.
 */
@Configuration(proxyBeanMethods = false)
@Profile("test")
public class FixedClockTestConfig {

  public static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");

  @Bean
  Clock clock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }
}
