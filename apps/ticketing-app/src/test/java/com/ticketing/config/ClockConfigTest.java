package com.ticketing.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** A small context with only the clock beans: under `test`, the clock is frozen and UTC. */
@SpringBootTest(classes = {ClockConfig.class, FixedClockTestConfig.class})
@ActiveProfiles("test")
class ClockConfigTest {

  @Autowired Clock clock;

  @Test
  void should_useFrozenUtcClock_when_profileIsTest() {
    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    assertThat(Instant.now(clock)).isEqualTo(FixedClockTestConfig.NOW);
  }
}
