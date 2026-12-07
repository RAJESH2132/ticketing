package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** POST /api/v1/auth/login and GET /api/v1/users/me against the real app (step 1b). */
class LoginIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";

  /** The app's own decoder: checks signature, issuer, audience and expiry. */
  @Autowired JwtDecoder jwtDecoder;

  private final String email = "user-" + UUID.randomUUID() + "@example.com";
  private String userId;

  @BeforeEach
  void registerUser() throws Exception {
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Ana"}
            """
                .formatted(email, PASSWORD));
    assertThat(registered.statusCode()).isEqualTo(201);
    userId = jsonField(registered.body(), "id");
  }

  private HttpResponse<String> login(String loginEmail, String password) throws Exception {
    return postJson(
        "/api/v1/auth/login",
        """
        {"email": "%s", "password": "%s"}
        """
            .formatted(loginEmail, password));
  }

  @Test
  void should_return200WithBearerAccessToken_when_credentialsAreValid() throws Exception {
    HttpResponse<String> response = login(email, PASSWORD);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).contains("\"tokenType\":\"Bearer\"", "\"expiresIn\":900");
    assertThat(jsonField(response.body(), "accessToken")).startsWith("eyJ");
  }

  @Test
  void should_issueSignedTokenWithSpecClaims_when_loginSucceeds() throws Exception {
    String token = jsonField(login(email, PASSWORD).body(), "accessToken");

    Jwt jwt = jwtDecoder.decode(token);

    assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsKey("kid");
    assertThat(jwt.getSubject()).isEqualTo(userId);
    assertThat(jwt.getAudience()).containsExactly("ticketing-api");
    assertThat(jwt.getIssuer()).hasToString("http://localhost:8080");
    assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
    assertThat(jwt.getId()).isNotBlank();
    assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()))
        .isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void should_answerIdentically_when_passwordIsWrongOrEmailIsUnknown() throws Exception {
    HttpResponse<String> wrongPassword = login(email, "wrong password here");
    HttpResponse<String> unknownEmail = login("nobody-" + UUID.randomUUID() + "@x.com", PASSWORD);

    assertThat(wrongPassword.statusCode()).isEqualTo(401);
    assertThat(unknownEmail.statusCode()).isEqualTo(401);
    assertThat(jsonField(wrongPassword.body(), "code")).isEqualTo("UNAUTHENTICATED");
    assertThat(jsonField(unknownEmail.body(), "code")).isEqualTo("UNAUTHENTICATED");
    assertThat(jsonField(unknownEmail.body(), "detail"))
        .isEqualTo(jsonField(wrongPassword.body(), "detail"));
  }

  @Test
  void should_takeAboutAsLong_when_emailIsUnknownAsWhenPasswordIsWrong() throws Exception {
    login(email, "warm-up password"); // first call pays JIT warm-up

    long wrongPasswordMillis = millis(() -> login(email, "wrong password here"));
    long unknownEmailMillis =
        millis(() -> login("nobody-" + UUID.randomUUID() + "@x.com", PASSWORD));

    // Without the dummy-hash check, an unknown email answers ~50x faster than a wrong password.
    assertThat(unknownEmailMillis).isGreaterThan(wrongPasswordMillis / 2);
  }

  @Test
  void should_returnOwnProfile_when_validTokenIsSent() throws Exception {
    String token = jsonField(login(email, PASSWORD).body(), "accessToken");

    HttpResponse<String> me = getWithBearer("/api/v1/users/me", token);

    assertThat(me.statusCode()).isEqualTo(200);
    assertThat(me.body()).contains("\"id\":\"" + userId + "\"", "\"email\":\"" + email + "\"");
  }

  @Test
  void should_return401_when_noTokenIsSent() throws Exception {
    assertThat(get("/api/v1/users/me").statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_tokenPayloadIsTampered() throws Exception {
    String token = jsonField(login(email, PASSWORD).body(), "accessToken");
    String[] parts = token.split("\\.");
    String forgedPayload =
        java.util.Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(
                new String(java.util.Base64.getUrlDecoder().decode(parts[1]))
                    .replace("\"USER\"", "\"ADMIN\"")
                    .getBytes());
    String forged = parts[0] + "." + forgedPayload + "." + parts[2];

    assertThat(getWithBearer("/api/v1/users/me", forged).statusCode()).isEqualTo(401);
  }

  @Test
  void should_publishOnlyThePublicKey_when_jwksIsRequestedWithoutToken() throws Exception {
    String token = jsonField(login(email, PASSWORD).body(), "accessToken");

    HttpResponse<String> jwks = get("/.well-known/jwks.json");

    assertThat(jwks.statusCode()).isEqualTo(200);
    assertThat(jwks.body()).contains("\"kty\":\"RSA\"", "\"n\":", "\"e\":");
    // d, p, q are parts of the PRIVATE key: publishing them would let anyone forge tokens.
    assertThat(jwks.body()).doesNotContain("\"d\":", "\"p\":", "\"q\":");
    // The kid in the JWKS is the kid in our tokens' header, so a verifier can match them.
    assertThat(jsonField(jwks.body(), "kid"))
        .isEqualTo(jwtDecoder.decode(token).getHeaders().get("kid"));
  }

  private interface Call {
    void run() throws Exception;
  }

  private static long millis(Call call) throws Exception {
    long start = System.nanoTime();
    call.run();
    return (System.nanoTime() - start) / 1_000_000;
  }
}
