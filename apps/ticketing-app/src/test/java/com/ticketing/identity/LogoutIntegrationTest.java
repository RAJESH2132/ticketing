package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** POST /api/v1/auth/logout: revokes the family and deletes the cookie (step 1d). */
class LogoutIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String LOGOUT = "/api/v1/auth/logout";
  private static final String REFRESH = "/api/v1/auth/refresh";

  private final String email = "logout-" + UUID.randomUUID() + "@example.com";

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

  private String loginRefreshToken() throws Exception {
    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/login",
            """
            {"email": "%s", "password": "%s"}
            """
                .formatted(email, PASSWORD));
    assertThat(response.statusCode()).isEqualTo(200);
    return cookieValue(response, "rt");
  }

  @Test
  void should_return204AndDeleteCookie_when_loggedOut() throws Exception {
    HttpResponse<String> response = postFromFrontend(LOGOUT, loginRefreshToken());

    assertThat(response.statusCode()).isEqualTo(204);
    // Same name and path as the original cookie, empty value, Max-Age=0: the browser deletes it
    assertThat(setCookieHeader(response, "rt")).contains("Max-Age=0", "Path=/api/v1/auth");
    assertThat(cookieValue(response, "rt")).isEmpty();
  }

  @Test
  void should_rejectRefresh_when_familyWasLoggedOut() throws Exception {
    String first = loginRefreshToken();
    HttpResponse<String> rotated = postFromFrontend(REFRESH, first);
    String newest = cookieValue(rotated, "rt");

    postFromFrontend(LOGOUT, newest);

    assertThat(postFromFrontend(REFRESH, newest).statusCode()).isEqualTo(401);
  }

  @Test
  void should_keepOtherDevicesLoggedIn_when_oneDeviceLogsOut() throws Exception {
    String phone = loginRefreshToken();
    String laptop = loginRefreshToken();

    postFromFrontend(LOGOUT, phone);

    assertThat(postFromFrontend(REFRESH, laptop).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return204_when_noRefreshCookieIsSent() throws Exception {
    // Logging out twice (or with an expired session) is not an error
    HttpResponse<String> response = postFromFrontend(LOGOUT, null);

    assertThat(response.statusCode()).isEqualTo(204);
    assertThat(setCookieHeader(response, "rt")).contains("Max-Age=0");
  }

  @Test
  void should_return204_when_refreshTokenIsUnknown() throws Exception {
    assertThat(postFromFrontend(LOGOUT, "unknown-" + UUID.randomUUID()).statusCode())
        .isEqualTo(204);
  }
}
