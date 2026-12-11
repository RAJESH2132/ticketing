package com.ticketing.identity.internal.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * P1-T2 part 2c-2: Microsoft's "common" endpoint serves every organisation (tenant), and each one
 * signs ID tokens with its OWN issuer: https://login.microsoftonline.com/{tenant-id}/v2.0. A fixed
 * issuer check is impossible, so we check the SHAPE of `iss` and that its tenant id equals the
 * token's `tid` claim. Pure unit tests: no Spring context, no network.
 */
class MicrosoftIssuerValidatorTest {

  private static final String TENANT = "9188040d-6c67-4c5b-b112-36a304b66dad"; // a real-looking id

  private final MicrosoftIssuerValidator validator = new MicrosoftIssuerValidator();

  private static Jwt idToken(String issuer, String tid) {
    Jwt.Builder token =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .issuer(issuer)
            .subject("ms-subject")
            .audience(List.of("our-client-id"))
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(300));
    if (tid != null) {
      token.claim("tid", tid);
    }
    return token.build();
  }

  private static String issuerOf(String tenant) {
    return "https://login.microsoftonline.com/" + tenant + "/v2.0";
  }

  // ---------------------------------------------------------------- the validator alone

  @Test
  void should_accept_when_issuerHasMicrosoftShapeAndMatchesTid() {
    assertThat(validator.validate(idToken(issuerOf(TENANT), TENANT)).hasErrors()).isFalse();
  }

  @Test
  void should_reject_when_issuerTenantDiffersFromTid() {
    String otherTenant = UUID.randomUUID().toString();

    assertThat(validator.validate(idToken(issuerOf(otherTenant), TENANT)).hasErrors()).isTrue();
  }

  @Test
  void should_reject_when_issuerIsNotMicrosoft() {
    // right shape, wrong host: a token minted by someone else
    String fake = "https://login.evil.example/" + TENANT + "/v2.0";

    assertThat(validator.validate(idToken(fake, TENANT)).hasErrors()).isTrue();
  }

  @Test
  void should_reject_when_issuerIsTheOldV1Format() {
    String v1 = "https://sts.windows.net/" + TENANT + "/";

    assertThat(validator.validate(idToken(v1, TENANT)).hasErrors()).isTrue();
  }

  @Test
  void should_reject_when_issuerHasExtraText() {
    String padded = issuerOf(TENANT) + "/extra";

    assertThat(validator.validate(idToken(padded, TENANT)).hasErrors()).isTrue();
  }

  @Test
  void should_reject_when_tidClaimIsMissing() {
    assertThat(validator.validate(idToken(issuerOf(TENANT), null)).hasErrors()).isTrue();
  }

  @Test
  void should_nameTheProblem_when_rejecting() {
    assertThat(validator.validate(idToken(issuerOf(TENANT), null)).getErrors())
        .singleElement()
        .satisfies(error -> assertThat(error.getErrorCode()).isEqualTo("invalid_id_token"));
  }

  // ---------------------------------------------------------------- wired into ID-token checks

  private static ClientRegistration.Builder registration(String id) {
    return ClientRegistration.withRegistrationId(id)
        .clientId("our-client-id")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
        .authorizationUri("https://idp.example/authorize")
        .tokenUri("https://idp.example/token")
        .jwkSetUri("https://idp.example/keys");
  }

  @Test
  void should_checkMicrosoftIssuerShape_when_microsoftHasNoFixedIssuer() {
    // real-oidc profile: Microsoft "common" endpoints, no issuer-uri
    OAuth2TokenValidator<Jwt> checks =
        IdTokenValidationConfig.idTokenValidator(registration("microsoft").build());

    assertThat(checks.validate(idToken(issuerOf(TENANT), TENANT)).hasErrors()).isFalse();
    assertThat(checks.validate(idToken("https://login.evil.example/x/v2.0", TENANT)).hasErrors())
        .isTrue();
  }

  @Test
  void should_keepSpringsExactIssuerCheck_when_issuerIsFixed() {
    // Google, and the mock in tests: one known issuer → Spring's own exact comparison
    OAuth2TokenValidator<Jwt> checks =
        IdTokenValidationConfig.idTokenValidator(
            registration("google").issuerUri("https://accounts.google.com").build());

    assertThat(checks.validate(idToken("https://accounts.google.com", null)).hasErrors()).isFalse();
    assertThat(checks.validate(idToken("https://accounts.evil.example", null)).hasErrors())
        .isTrue();
  }

  @Test
  void should_stillCheckAudience_when_microsoftIssuerIsFine() {
    // our validator is ADDED to Spring's checks, it does not replace them
    Jwt wrongAudience =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .issuer(issuerOf(TENANT))
            .subject("ms-subject")
            .audience(List.of("someone-elses-app"))
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(300))
            .claim("tid", TENANT)
            .build();

    assertThat(
            IdTokenValidationConfig.idTokenValidator(registration("microsoft").build())
                .validate(wrongAudience)
                .hasErrors())
        .isTrue();
  }
}
