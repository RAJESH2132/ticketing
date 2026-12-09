package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The cookie endpoints (/auth/refresh, /auth/logout) need a double-submit CSRF token AND our Origin
 * (SPEC 7.4, step 1d). Bearer endpoints are exempt.
 */
class CsrfProtectionIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String REFRESH = "/api/v1/auth/refresh";
  private static final String LOGOUT = "/api/v1/auth/logout";
  private static final String EVIL_ORIGIN = "https://evil.example";

  private final String email = "csrf-" + UUID.randomUUID() + "@example.com";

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

  @Test
  void should_setReadableCsrfCookie_when_loginSucceeds() throws Exception {
    HttpResponse<String> response = login();

    String header = setCookieHeader(response, "XSRF-TOKEN");
    // The frontend's JavaScript must read it to copy it into the header: NOT HttpOnly
    assertThat(header).doesNotContain("HttpOnly");
    assertThat(cookieValue(response, "XSRF-TOKEN")).isNotBlank();
  }

  @Test
  void should_acceptRefresh_when_serverIssuedCsrfTokenIsEchoed() throws Exception {
    HttpResponse<String> loggedIn = login();
    String rt = cookieValue(loggedIn, "rt");
    String csrf = cookieValue(loggedIn, "XSRF-TOKEN");

    HttpResponse<String> response =
        postWithHeaders(
            REFRESH,
            "Cookie",
            "rt=" + rt + "; XSRF-TOKEN=" + csrf,
            "X-XSRF-TOKEN",
            csrf,
            "Origin",
            FRONTEND_ORIGIN);

    assertThat(response.statusCode()).isEqualTo(200);
  }

  @Test
  void should_return403AndNotRotate_when_csrfHeaderIsMissing() throws Exception {
    String rt = cookieValue(login(), "rt");

    // What a forged cross-site form can do: send our cookies, but no custom header
    HttpResponse<String> forged =
        postWithHeaders(
            REFRESH,
            "Cookie",
            "rt=" + rt + "; XSRF-TOKEN=" + CSRF_TOKEN,
            "Origin",
            FRONTEND_ORIGIN);

    assertThat(forged.statusCode()).isEqualTo(403);
    // Rejected before the controller: the token was not used up
    assertThat(postFromFrontend(REFRESH, rt).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return403_when_csrfHeaderDoesNotMatchCookie() throws Exception {
    String rt = cookieValue(login(), "rt");

    HttpResponse<String> response =
        postWithHeaders(
            REFRESH,
            "Cookie",
            "rt=" + rt + "; XSRF-TOKEN=" + CSRF_TOKEN,
            "X-XSRF-TOKEN",
            "a-guessed-value",
            "Origin",
            FRONTEND_ORIGIN);

    assertThat(response.statusCode()).isEqualTo(403);
  }

  @Test
  void should_return403AndKeepFamily_when_logoutHasNoCsrfHeader() throws Exception {
    String rt = cookieValue(login(), "rt");

    // A forged logout would let any site log our users out
    HttpResponse<String> forged =
        postWithHeaders(
            LOGOUT, "Cookie", "rt=" + rt + "; XSRF-TOKEN=" + CSRF_TOKEN, "Origin", FRONTEND_ORIGIN);

    assertThat(forged.statusCode()).isEqualTo(403);
    assertThat(postFromFrontend(REFRESH, rt).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return403AndNotRotate_when_originIsForeign() throws Exception {
    String rt = cookieValue(login(), "rt");

    // Even with a valid CSRF pair: the Origin check is a second, independent layer
    HttpResponse<String> response =
        postWithHeaders(
            REFRESH,
            "Cookie",
            "rt=" + rt + "; XSRF-TOKEN=" + CSRF_TOKEN,
            "X-XSRF-TOKEN",
            CSRF_TOKEN,
            "Origin",
            EVIL_ORIGIN);

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(postFromFrontend(REFRESH, rt).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return403_when_originIsMissing() throws Exception {
    String rt = cookieValue(login(), "rt");

    // Strict choice (1d): browsers always send Origin on POST; a missing one is not our frontend
    HttpResponse<String> response =
        postWithHeaders(
            REFRESH,
            "Cookie",
            "rt=" + rt + "; XSRF-TOKEN=" + CSRF_TOKEN,
            "X-XSRF-TOKEN",
            CSRF_TOKEN);

    assertThat(response.statusCode()).isEqualTo(403);
  }

  @Test
  void should_notRequireCsrf_when_endpointUsesNoCookie() throws Exception {
    // Login and register take no cookie, so there is nothing to forge: no CSRF, no Origin needed
    HttpResponse<String> loggedIn = login();
    String accessToken = jsonField(loggedIn.body(), "accessToken");

    // Bearer endpoints: a cross-site page can't make the browser add an Authorization header
    assertThat(getWithBearer("/api/v1/users/me", accessToken).statusCode()).isEqualTo(200);
  }
}
