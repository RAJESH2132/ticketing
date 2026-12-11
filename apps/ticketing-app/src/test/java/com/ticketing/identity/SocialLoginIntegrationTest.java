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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Social login against a real OIDC provider (mock-oauth2-server playing Google and Microsoft), step
 * 2a of P1-T2: the happy path. Each login walks the 9 steps of
 * docs/notes/p1-t2-oauth2-oidc-pkce-explained.md section 4, like a browser would.
 */
class SocialLoginIntegrationTest extends PostgresIntegrationTest {

  /** Where our app sends the browser after a successful social login (no tokens in it). */
  private static final String FRONTEND_CALLBACK = "http://localhost:5173/auth/callback";

  private static final String REFRESH = "/api/v1/auth/refresh";

  @Autowired JdbcTemplate jdbc;

  /**
   * A browser: keeps cookies (the short login session, ADR-006) and does NOT follow redirects by
   * itself, so every hop can be inspected.
   */
  private final HttpClient browser =
      HttpClient.newBuilder()
          .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  /** What the browser saw during one social login. */
  private record SocialLogin(
      HttpResponse<String> start, String authorizeUrl, HttpResponse<String> callback) {}

  /**
   * Logs in at the given provider as the given person.
   *
   * @param provider "google" or "microsoft" (our registration id = the mock's issuer path)
   * @param subject what the provider will put in `sub` (the person's id at that provider)
   * @param claimsJson what else the provider says, e.g. {"email": "...", "email_verified": true}
   */
  private SocialLogin loginWith(String provider, String subject, String claimsJson)
      throws Exception {
    // Steps 1-2: our app builds the authorization request and sends the browser to the provider
    HttpResponse<String> start = send(getUrl(appUrl("/oauth2/authorization/" + provider)));
    assertThat(start.statusCode()).as("start redirect").isEqualTo(302);
    String authorizeUrl = location(start);

    // Steps 3-4: the person logs in AT the provider (the mock's form: username → sub, claims)
    String form = "username=" + encode(subject) + "&claims=" + encode(claimsJson);
    HttpResponse<String> loggedIn =
        send(
            HttpRequest.newBuilder(URI.create(authorizeUrl))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build());
    assertThat(loggedIn.statusCode()).as("provider redirect back").isEqualTo(302);

    // Steps 5-8: back to our app with code + state; Spring checks state, exchanges the code
    // (with the PKCE verifier), validates the ID token; then OUR success handler runs
    HttpResponse<String> callback = send(getUrl(location(loggedIn)));
    return new SocialLogin(start, authorizeUrl, callback);
  }

  @Test
  void should_redirectToProviderWithStateNonceAndPkce_when_googleLoginStarts() throws Exception {
    HttpResponse<String> start = send(getUrl(appUrl("/oauth2/authorization/google")));

    assertThat(start.statusCode()).isEqualTo(302);
    String authorizeUrl = location(start);
    assertThat(authorizeUrl).startsWith(mockOidcUrl() + "/google/authorize");
    Map<String, String> params = queryParams(authorizeUrl);
    assertThat(params)
        .containsEntry("response_type", "code")
        .containsEntry("code_challenge_method", "S256") // PKCE, even for our confidential client
        .containsKeys("client_id", "state", "nonce", "code_challenge", "redirect_uri");
    assertThat(params.get("scope")).contains("openid", "email", "profile");
    assertThat(params.get("redirect_uri")).isEqualTo(appUrl("/login/oauth2/code/google"));
    // The short login session (ADR-006): HttpOnly, and Lax so it survives the return from Google
    assertThat(setCookieHeader(start, "JSESSIONID")).contains("HttpOnly", "SameSite=Lax");
  }

  @Test
  void should_createUserAndGoogleIdentity_when_firstGoogleLogin() throws Exception {
    String subject = "google-" + UUID.randomUUID();
    String email = "ana-" + UUID.randomUUID() + "@example.com";

    SocialLogin login =
        loginWith(
            "google",
            subject,
            """
            {"email": "%s", "email_verified": true, "name": "Ana"}\
            """
                .formatted(email));

    assertThat(location(login.callback())).isEqualTo(FRONTEND_CALLBACK);
    Map<String, Object> identity =
        jdbc.queryForMap(
            "SELECT provider, email::text AS email, email_verified, user_id FROM user_identities"
                + " WHERE provider = 'GOOGLE' AND provider_subject = ?",
            subject);
    assertThat(identity).containsEntry("email", email).containsEntry("email_verified", true);
    Map<String, Object> user =
        jdbc.queryForMap(
            "SELECT email::text AS email, password_hash, display_name, status FROM users WHERE id = ?",
            identity.get("user_id"));
    assertThat(user.get("email")).hasToString(email); // a verified email becomes the user's
    assertThat(user)
        .containsEntry("password_hash", null) // social-only: no password
        .containsEntry("display_name", "Ana")
        .containsEntry("status", "ACTIVE");
  }

  @Test
  void should_setRefreshCookieAndRedirectWithoutTokens_when_socialLoginSucceeds() throws Exception {
    String email = "bo-" + UUID.randomUUID() + "@example.com";

    SocialLogin login =
        loginWith(
            "google",
            "google-" + UUID.randomUUID(),
            """
            {"email": "%s", "email_verified": true, "name": "Bo"}\
            """
                .formatted(email));

    // No token (and no code) in the URL the browser lands on: URLs leak (notes p1-t2 Q1)
    assertThat(location(login.callback())).isEqualTo(FRONTEND_CALLBACK);
    // Our own refresh cookie, exactly as after a password login (P1-T1)
    assertThat(setCookieHeader(login.callback(), "rt"))
        .contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/auth");

    // The frontend callback page then calls /auth/refresh and gets OUR access token
    HttpResponse<String> refreshed = postFromFrontend(REFRESH, cookieValue(login.callback(), "rt"));
    assertThat(refreshed.statusCode()).isEqualTo(200);
    HttpResponse<String> me =
        getWithBearer("/api/v1/users/me", jsonField(refreshed.body(), "accessToken"));
    assertThat(me.statusCode()).isEqualTo(200);
    assertThat(jsonField(me.body(), "email")).isEqualTo(email);
  }

  @Test
  void should_reuseSameUser_when_sameGoogleSubjectLogsInAgain() throws Exception {
    String subject = "google-" + UUID.randomUUID();
    String claims =
        """
        {"email": "cy-%s@example.com", "email_verified": true, "name": "Cy"}\
        """
            .formatted(UUID.randomUUID());

    loginWith("google", subject, claims);
    SocialLogin second = loginWith("google", subject, claims);

    assertThat(location(second.callback())).isEqualTo(FRONTEND_CALLBACK);
    List<Map<String, Object>> identities =
        jdbc.queryForList(
            "SELECT user_id FROM user_identities WHERE provider = 'GOOGLE' AND provider_subject = ?",
            subject);
    assertThat(identities).hasSize(1); // recognised by (provider, sub): no second identity/user
    assertThat(postFromFrontend(REFRESH, cookieValue(second.callback(), "rt")).statusCode())
        .isEqualTo(200);
  }

  @Test
  void should_keepProvidersApart_when_googleAndMicrosoftSendTheSameSubject() throws Exception {
    // The identity key is the PAIR (provider, sub): the same sub at two providers is two people
    String subject = "shared-" + UUID.randomUUID();

    loginWith(
        "google",
        subject,
        """
        {"email": "g-%s@example.com", "email_verified": true, "name": "G"}\
        """
            .formatted(UUID.randomUUID()));
    loginWith(
        "microsoft",
        subject,
        """
        {"email": "m-%s@example.com", "email_verified": true, "name": "M"}\
        """
            .formatted(UUID.randomUUID()));

    List<String> owners =
        jdbc.queryForList(
            "SELECT DISTINCT user_id::text FROM user_identities WHERE provider_subject = ?",
            String.class,
            subject);
    assertThat(owners).hasSize(2);
  }

  // --- browser helpers -------------------------------------------------------------------------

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

  private static Map<String, String> queryParams(String url) {
    String query = URI.create(url).getRawQuery();
    Map<String, String> params = new java.util.HashMap<>();
    for (String pair : query.split("&")) {
      String[] kv = pair.split("=", 2);
      params.put(
          java.net.URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
          kv.length > 1 ? java.net.URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
    }
    return params;
  }
}
