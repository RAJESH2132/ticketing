package com.ticketing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * Loads the real application.yml with a given environment profile, without starting the app's beans
 * (no auto-configuration), and checks which profiles end up active (SPEC 4.2 groups).
 */
class ProfileGroupsTest {

  @Configuration(proxyBeanMethods = false)
  static class NoBeans {}

  private static String[] activeProfilesFor(String environmentProfile) {
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(NoBeans.class)
            .web(WebApplicationType.NONE)
            .profiles(environmentProfile)
            .logStartupInfo(false)
            .run()) {
      return context.getEnvironment().getActiveProfiles();
    }
  }

  @Test
  void should_activateLocalFeatureProfiles_when_localProfileIsActive() {
    assertThat(activeProfilesFor("local"))
        .contains("local", "mock-oidc", "mock-payment", "mailpit", "redis-ratelimit");
  }

  @Test
  void should_activateRealOidcAndNoMocks_when_prodProfileIsActive() {
    assertThat(activeProfilesFor("prod"))
        .contains("prod", "real-oidc", "redis-ratelimit", "observability")
        .doesNotContain("mock-oidc", "mock-payment");
  }
}
