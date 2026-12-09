package com.ticketing.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("ticketing.security")
@Validated
public record SecurityProperties(
    @NotBlank String issuer,
    @NotBlank String audience,
    @NotNull @DurationMin(minutes = 1) Duration accessTokenTtl,
    @NotNull @DurationMin(hours = 1) Duration refreshTokenTtl,
    @NotNull @Valid RefreshCookie refreshCookie,
    @NotEmpty List<String> corsAllowedOrigins) {
  public record RefreshCookie(@NotBlank String name, @NotBlank String sameSite, boolean secure) {}
}
