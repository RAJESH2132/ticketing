package com.ticketing.identity.internal.infra;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;

/** How ID tokens from social providers are checked (P1-T2 2c). */
@Configuration(proxyBeanMethods = false)
class IdTokenValidationConfig {

  /** Spring's oauth2Login picks up this bean and uses it to decode + check every ID token. */
  @Bean
  JwtDecoderFactory<ClientRegistration> idTokenDecoderFactory() {
    OidcIdTokenDecoderFactory factory = new OidcIdTokenDecoderFactory();
    factory.setJwtValidatorFactory(IdTokenValidationConfig::idTokenValidator);
    return factory;
  }

  /** Spring's standard checks, plus the Microsoft shape check where no fixed issuer exists. */
  static OAuth2TokenValidator<Jwt> idTokenValidator(ClientRegistration registration) {
    OAuth2TokenValidator<Jwt> springChecks =
        new DelegatingOAuth2TokenValidator<>(
            new JwtTimestampValidator(), // exp / iat
            new OidcIdTokenValidator(registration)); // iss (if fixed), aud, required claims

    boolean microsoftWithoutFixedIssuer =
        "microsoft".equals(registration.getRegistrationId())
            && registration.getProviderDetails().getIssuerUri() == null;

    return microsoftWithoutFixedIssuer
        ? new DelegatingOAuth2TokenValidator<>(springChecks, new MicrosoftIssuerValidator())
        : springChecks;
  }
}
