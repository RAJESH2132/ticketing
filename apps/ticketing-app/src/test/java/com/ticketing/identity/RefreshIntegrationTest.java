package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Refresh tokens: cookie, rotation, reuse detection, expiry and concurrency (step 1c, ADR-005). */
class RefreshIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String REFRESH = "/api/v1/auth/refresh";
  private static final String COOKIE = "rt";

  @Autowired JdbcTemplate jdbc;

  private final String email = "refresh-" + UUID.randomUUID() + "@example.com";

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
  }

  private HttpResponse<String> login() throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/login",
            """
            {"email": "%s", "password": "%s"}
            """
                .formatted(email, PASSWORD));
    assertThat(response.statusCode()).isEqualTo(200);
    return response;
  }

  /** Since 1d a refresh needs CSRF + Origin too, so it goes through the frontend helper. */
  private HttpResponse<String> refresh(String refreshToken) throws Exception {
    return postFromFrontend(REFRESH, refreshToken);
  }

  private static String sha256Hex(String value) throws Exception {
    byte[] digest =
        MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
    return HexFormat.of().formatHex(digest);
  }

  @Test
  void should_setHttpOnlyStrictRefreshCookie_when_loginSucceeds() throws Exception {
    HttpResponse<String> response = login();

    String header = setCookieHeader(response, COOKIE);
    assertThat(header)
        .contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/auth", "Max-Age=604800");
    // 256 random bits, Base64url without padding = 43 characters
    assertThat(cookieValue(response, COOKIE)).hasSize(43).doesNotContain("=", "+", "/");
  }

  @Test
  void should_storeOnlySha256OfRefreshToken_when_loginSucceeds() throws Exception {
    String rawToken = cookieValue(login(), COOKIE);

    List<String> storedForToken =
        jdbc.queryForList(
            "SELECT token_hash FROM refresh_tokens WHERE token_hash IN (?, ?)",
            String.class,
            rawToken,
            sha256Hex(rawToken));

    assertThat(storedForToken).containsExactly(sha256Hex(rawToken));
  }

  @Test
  void should_returnNewAccessTokenAndRotateCookie_when_refreshTokenIsValid() throws Exception {
    String firstToken = cookieValue(login(), COOKIE);

    HttpResponse<String> refreshed = refresh(firstToken);

    assertThat(refreshed.statusCode()).isEqualTo(200);
    assertThat(refreshed.body()).contains("\"tokenType\":\"Bearer\"", "\"expiresIn\":900");
    String newAccessToken = jsonField(refreshed.body(), "accessToken");
    assertThat(getWithBearer("/api/v1/users/me", newAccessToken).statusCode()).isEqualTo(200);
    assertThat(cookieValue(refreshed, COOKIE)).isNotEqualTo(firstToken);
  }

  @Test
  void should_return401_when_noRefreshCookieIsSent() throws Exception {
    HttpResponse<String> response = postFromFrontend(REFRESH, null);

    assertThat(response.statusCode()).isEqualTo(401);
  }

  @Test
  void should_return401_when_refreshTokenIsUnknown() throws Exception {
    HttpResponse<String> response = refresh("not-a-real-token-" + UUID.randomUUID());

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(jsonField(response.body(), "code")).isEqualTo("UNAUTHENTICATED");
  }

  @Test
  void should_return401_when_refreshTokenIsExpired() throws Exception {
    String token = cookieValue(login(), COOKIE);
    jdbc.update(
        "UPDATE refresh_tokens SET expires_at = now() - interval '1 minute' WHERE token_hash = ?",
        sha256Hex(token));

    assertThat(refresh(token).statusCode()).isEqualTo(401);
  }

  @Test
  void should_revokeWholeFamily_when_rotatedTokenIsReused() throws Exception {
    String first = cookieValue(login(), COOKIE);
    HttpResponse<String> rotated = refresh(first);
    assertThat(rotated.statusCode()).isEqualTo(200);
    String second = cookieValue(rotated, COOKIE);

    // The thief (or the user) replays the already-used first token
    HttpResponse<String> replay = refresh(first);

    assertThat(replay.statusCode()).isEqualTo(401);
    // The newest token of the same login is dead too: everyone must log in again
    assertThat(refresh(second).statusCode()).isEqualTo(401);
  }

  @Test
  void should_keepOtherLoginsWorking_when_oneFamilyIsRevoked() throws Exception {
    String phone = cookieValue(login(), COOKIE);
    String laptop = cookieValue(login(), COOKIE);
    refresh(phone);
    refresh(phone); // reuse: revokes only the phone's family

    assertThat(refresh(laptop).statusCode()).isEqualTo(200);
  }

  @Test
  void should_haveExactlyOneWinner_when_sameTokenIsRefreshedConcurrently() throws Exception {
    String token = cookieValue(login(), COOKIE);
    CountDownLatch start = new CountDownLatch(1);
    Callable<HttpResponse<String>> attempt =
        () -> {
          start.await();
          return refresh(token);
        };

    List<HttpResponse<String>> results;
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
      Future<HttpResponse<String>> a = pool.submit(attempt);
      Future<HttpResponse<String>> b = pool.submit(attempt);
      start.countDown(); // release both at the same moment
      results = List.of(a.get(), b.get());
    }

    assertThat(results).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 401);
    // Strict option (ADR-005): the loser counts as reuse, so the winner's new token is revoked too
    HttpResponse<String> winner =
        results.stream().filter(r -> r.statusCode() == 200).findFirst().orElseThrow();
    assertThat(refresh(cookieValue(winner, COOKIE)).statusCode()).isEqualTo(401);
  }
}
