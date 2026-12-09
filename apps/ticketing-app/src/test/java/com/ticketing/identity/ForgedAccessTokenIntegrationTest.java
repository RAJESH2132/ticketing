package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Every way to forge an access token must end in 401 on a protected endpoint (SPEC 8.1 P1-T1
 * tests). Each forgery changes exactly ONE thing compared to {@link #validToken()}.
 */
class ForgedAccessTokenIntegrationTest extends PostgresIntegrationTest {

  private static final String ME = "/api/v1/users/me";
  private static final String ISSUER = "http://localhost:8080";
  private static final String AUDIENCE = "ticketing-api";

  /** The app's own encoder: signs with the app's private key, like TokenService does. */
  @Autowired JwtEncoder appEncoder;

  private String userId;

  @BeforeEach
  void registerUser() throws Exception {
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "forge-%s@example.com", "password": "correct horse battery", "displayName": "Ana"}
            """
                .formatted(UUID.randomUUID()));
    assertThat(registered.statusCode()).isEqualTo(201);
    userId = jsonField(registered.body(), "id");
  }

  private JwtClaimsSet.Builder claims() {
    Instant now = Instant.now();
    return JwtClaimsSet.builder()
        .subject(userId)
        .issuer(ISSUER)
        .audience(List.of(AUDIENCE))
        .issuedAt(now)
        .expiresAt(now.plus(Duration.ofMinutes(15)))
        .id(UUID.randomUUID().toString())
        .claim("roles", List.of("USER"));
  }

  private static String sign(JwtEncoder encoder, JwtClaimsSet claims) {
    JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
    return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }

  private String validToken() {
    return sign(appEncoder, claims().build());
  }

  @Test
  void should_return200_when_tokenIsValid() throws Exception {
    // Control: proves the builder above makes tokens the app accepts, so each 401 below is
    // caused by the one thing that test changes, not by a broken test.
    assertThat(getWithBearer(ME, validToken()).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return401_when_tokenIsExpired() throws Exception {
    // Beyond the decoder's 60 s clock-skew allowance
    Instant past = Instant.now().minus(Duration.ofMinutes(30));
    String expired =
        sign(
            appEncoder,
            claims().issuedAt(past).expiresAt(past.plus(Duration.ofMinutes(15))).build());

    assertThat(getWithBearer(ME, expired).statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_algIsNone() throws Exception {
    // The classic attack: header says "no signature", payload says whatever the attacker likes
    Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    long exp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
    String header =
        b64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String payload =
        b64.encodeToString(
            """
            {"sub":"%s","iss":"%s","aud":"%s","exp":%d,"roles":["ADMIN"]}\
            """
                .formatted(userId, ISSUER, AUDIENCE, exp)
                .getBytes(StandardCharsets.UTF_8));
    String unsigned = header + "." + payload + ".";

    assertThat(getWithBearer(ME, unsigned).statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_audienceIsAnotherService() throws Exception {
    // A real token from our issuer, but meant for someone else
    String forOtherService = sign(appEncoder, claims().audience(List.of("billing-api")).build());

    assertThat(getWithBearer(ME, forOtherService).statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_issuerIsUnknown() throws Exception {
    String wrongIssuer = sign(appEncoder, claims().issuer("https://evil.example").build());

    assertThat(getWithBearer(ME, wrongIssuer).statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_signedWithAnotherKey() throws Exception {
    // The attacker makes their own RSA key pair: perfect claims, wrong signature
    RSAKey attackerKey = new RSAKeyGenerator(2048).keyID("attacker").generate();
    JwtEncoder attackerEncoder =
        new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(attackerKey)));

    assertThat(getWithBearer(ME, sign(attackerEncoder, claims().build())).statusCode())
        .isEqualTo(401);
  }
}
