package com.ticketing.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
class ClockConfig {
  @Bean
  @Profile("!test")
  Clock clock() {
    return Clock.systemUTC();
  }
}
