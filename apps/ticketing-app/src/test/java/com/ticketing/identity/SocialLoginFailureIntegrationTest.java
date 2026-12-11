package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T2 part 2c: every way a social login can FAIL ends the same way: a redirect to the SPA's
 * friendly error page, no refresh cookie, nothing half-written in the database, and the short login
 * session thrown away (ADR-006), so the person must start again.
 */
class SocialLoginFailureIntegrationTest extends PostgresIntegrationTest {

  private static final String FRONTEND_ERROR = "http://localhost:5173/login?error=social";
  private static final String FRONTEND_CALLBACK = "http://localhost:5173/auth/callback";

  @Autowired JdbcTemplate jdbc;

  /** A browser: keeps cookies (the login session), does not follow redirects by itself. */
  private final HttpClient browser =
      HttpClient.newBuilder()
          .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  /**
   * Steps 1-4 of a Google login: start at our app, log in at the provider, and return the callback
   * URL the provider sends the browser to (with code + state) WITHOUT visiting it yet.
   */
  private String callbackUrlAfterGoogleLogin(String subject, String claimsJson) throws Exception {
    HttpResponse<String> start = send(getUrl(appUrl("/oauth2/authorization/google")));
    assertThat(start.statusCode()).as("start redirect").isEqualTo(302);
    String form = "username=" + encode(subject) + "&claims=" + encode(claimsJson);
    HttpResponse<String> loggedIn =
        send(
            HttpRequest.newBuilder(URI.create(location(start)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build());
    assertThat(loggedIn.statusCode()).as("provider redirect back").isEqualTo(302);
    return location(loggedIn);
  }

  private static String verifiedClaims(String email) {
    return """
    {"email": "%s", "email_verified": true, "name": "Pat"}\
    """
        .formatted(email);
  }

  private static String uniqueEmail(String prefix) {
    return prefix + "-" + UUID.randomUUID() + "@example.com";
  }

  /** The 3 things every failure must show. */
  private static void assertFailedCleanly(HttpResponse<String> callback) {
    assertThat(callback.statusCode()).isEqualTo(302);
    assertThat(location(callback)).isEqualTo(FRONTEND_ERROR); // friendly page, not 401/500
    assertThat(callback.headers().allValues("Set-Cookie"))
        .noneMatch(c -> c.startsWith("rt=")); // no session for anyone
  }

  // ------------------------------------------------------------ the redirect dance goes wrong

  @Test
  void should_redirectToErrorPage_when_stateIsTampered() throws Exception {
    String callbackUrl =
        callbackUrlAfterGoogleLogin("g-" + UUID.randomUUID(), verifiedClaims(uniqueEmail("t")));

    // login CSRF: the state in the URL is not the one we stored in the session
    String tampered = callbackUrl.replaceAll("state=[^&]+", "state=attacker-chosen");
    assertFailedCleanly(send(getUrl(tampered)));
  }

  @Test
  void should_requireNewLogin_when_anAttemptFailed() throws Exception {
    String callbackUrl =
        callbackUrlAfterGoogleLogin("g-" + UUID.randomUUID(), verifiedClaims(uniqueEmail("n")));
    send(getUrl(callbackUrl.replaceAll("state=[^&]+", "state=attacker-chosen"))); // fails

    // ADR-006: a failure throws the login session away, so even the genuine callback is refused
    assertFailedCleanly(send(getUrl(callbackUrl)));
  }

  @Test
  void should_redirectToErrorPage_when_callbackIsReplayed() throws Exception {
    String callbackUrl =
        callbackUrlAfterGoogleLogin("g-" + UUID.randomUUID(), verifiedClaims(uniqueEmail("r")));
    HttpResponse<String> first = send(getUrl(callbackUrl));
    assertThat(location(first)).isEqualTo(FRONTEND_CALLBACK); // control: the real login works

    // the same code + state again (e.g. from browser history): session gone, code already used
    assertFailedCleanly(send(getUrl(callbackUrl)));
  }

  @Test
  void should_redirectToErrorPage_when_personCancelsAtProvider() throws Exception {
    HttpResponse<String> start = send(getUrl(appUrl("/oauth2/authorization/google")));
    String state = queryParam(location(start), "state");

    // what Google sends when the person clicks "Cancel" on its consent screen
    assertFailedCleanly(
        send(
            getUrl(
                appUrl("/login/oauth2/code/google?error=access_denied&state=" + encode(state)))));
  }

  // ------------------------------------------------------------ ADR-007 rule 5: blocked users

  @Test
  void should_refuseAndWriteNothing_when_verifiedEmailBelongsToLockedUser() throws Exception {
    String email = uniqueEmail("locked");
    UUID locked = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, status, version, created_at)"
            + " VALUES (?, ?, 'x', 'Locked Lu', 'LOCKED', 0, now())",
        locked,
        email);

    assertFailedCleanly(
        send(getUrl(callbackUrlAfterGoogleLogin("g-" + UUID.randomUUID(), verifiedClaims(email)))));

    // the whole transaction rolled back: no identity linked, no refresh token
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM user_identities WHERE user_id = ?", Long.class, locked))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Long.class, locked))
        .isZero();
  }

  @Test
  void should_refuse_when_returningSocialUserWasLocked() throws Exception {
    String subject = "g-" + UUID.randomUUID();
    String claims = verifiedClaims(uniqueEmail("later"));
    assertThat(location(send(getUrl(callbackUrlAfterGoogleLogin(subject, claims)))))
        .isEqualTo(FRONTEND_CALLBACK); // first login fine
    jdbc.update(
        "UPDATE users SET status = 'LOCKED' WHERE id ="
            + " (SELECT user_id FROM user_identities WHERE provider_subject = ?)",
        subject);

    assertFailedCleanly(send(getUrl(callbackUrlAfterGoogleLogin(subject, claims))));
  }

  // ------------------------------------------------------------ helpers

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    return browser.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static HttpRequest getUrl(String url) {
    return HttpRequest.newBuilder(URI.create(url)).GET().build();
  }

  private static String location(HttpResponse<String> response) {
    return response
        .headers()
        .firstValue("Location")
        .orElseThrow(() ->
            new AssertionError(
                "No Location header; status "
                    + response.statusCode()
                    + ", body: "
                    + response.body()));
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static String queryParam(String url, String name) {
    for (String pair : URI.create(url).getRawQuery().split("&")) {
      String[] kv = pair.split("=", 2);
      if (kv[0].equals(name)) {
        return java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
      }
    }
    throw new AssertionError("no " + name + " in " + url);
  }
}
