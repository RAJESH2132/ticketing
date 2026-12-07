package com.ticketing.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("ticketing.security")
@Validated
public record SecurityProperties(
    @NotBlank String issuer,
    @NotBlank String audience,
    @NotNull @DurationMin(minutes = 1) Duration accessTokenTtl) {}
