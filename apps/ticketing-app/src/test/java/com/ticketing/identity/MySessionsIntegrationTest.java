package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T3 3c: "my sessions" (ADR-008). A session = one refresh-token family = one login on one
 * device. Ownership is checked in the query (owner in the WHERE), so someone else's session and a
 * session that doesn't exist give the same 404 (IDOR protection, SPEC 7.4).
 *
 * <p>GET /api/v1/users/me/sessions → {"items": [{"id", "userAgent", "ip", "startedAt",
 * "lastUsedAt"}]}; DELETE /api/v1/users/me/sessions/{id} → 204.
 */
class MySessionsIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String SESSIONS = "/api/v1/users/me/sessions";
  private static final String LAPTOP = "Laptop-Browser/1.0";
  private static final String PHONE = "Phone-Browser/2.0";

  @Autowired JdbcTemplate jdbc;

  /** One login = one session: its access token, raw refresh token and session (family) id. */
  private record Login(String accessToken, String refreshToken, String sessionId) {}

  private String anaEmail;
  private Login anaLaptop;
  private Login anaPhone;
  private Login bob;

  @BeforeEach
  void anaOnTwoDevicesAndBobOnOne() throws Exception {
    anaEmail = register();
    anaLaptop = login(anaEmail, LAPTOP);
    anaPhone = login(anaEmail, PHONE);
    bob = login(register(), LAPTOP);
  }

  // ---------- list ----------

  @Test
  void should_listOnlyMyActiveSessions_when_iAskForThem() throws Exception {
    HttpResponse<String> response = call("GET", SESSIONS, anaLaptop.accessToken(), null);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body())
        .contains("\"items\"", anaLaptop.sessionId(), anaPhone.sessionId(), LAPTOP, PHONE)
        .contains("\"startedAt\"", "\"lastUsedAt\"", "\"ip\"")
        .doesNotContain(bob.sessionId()); // never someone else's session
    assertThat(countOf(response.body(), "\"id\"")).isEqualTo(2);
  }

  @Test
  void should_neverExposeTokensOrHashes_when_sessionsAreListed() throws Exception {
    String body = call("GET", SESSIONS, anaLaptop.accessToken(), null).body();

    assertThat(body)
        .doesNotContain(anaPhone.refreshToken(), sha256Hex(anaPhone.refreshToken()))
        .doesNotContainIgnoringCase("hash")
        .doesNotContain("\"userId\"");
  }

  @Test
  void should_showOneSessionPerLogin_when_tokenWasRefreshed() throws Exception {
    String rotated = refresh(anaPhone.refreshToken());
    refresh(rotated); // the phone family now has 3 rows

    String body = call("GET", SESSIONS, anaLaptop.accessToken(), null).body();

    assertThat(countOf(body, anaPhone.sessionId())).isEqualTo(1);
    assertThat(countOf(body, "\"id\"")).isEqualTo(2);
  }

  @Test
  void should_notListSession_when_itWasLoggedOut() throws Exception {
    postFromFrontend("/api/v1/auth/logout", anaPhone.refreshToken());

    String body = call("GET", SESSIONS, anaLaptop.accessToken(), null).body();

    assertThat(body).contains(anaLaptop.sessionId()).doesNotContain(anaPhone.sessionId());
  }

  // ---------- revoke my own ----------

  @Test
  void should_logOutThatDeviceOnly_when_iRevokeMySession() throws Exception {
    HttpResponse<String> response =
        call("DELETE", SESSIONS + "/" + anaPhone.sessionId(), anaLaptop.accessToken(), null);

    assertThat(response.statusCode()).isEqualTo(204);
    assertThat(refreshStatus(anaPhone.refreshToken())).isEqualTo(401); // phone is logged out
    assertThat(refreshStatus(anaLaptop.refreshToken())).isEqualTo(200); // laptop still works
  }

  @Test
  void should_return404_when_sessionIsAlreadyRevoked() throws Exception {
    call("DELETE", SESSIONS + "/" + anaPhone.sessionId(), anaLaptop.accessToken(), null);

    HttpResponse<String> again =
        call("DELETE", SESSIONS + "/" + anaPhone.sessionId(), anaLaptop.accessToken(), null);

    assertThat(again.statusCode()).isEqualTo(404); // no ACTIVE session with that id any more
    assertThat(jsonField(again.body(), "code")).isEqualTo("NOT_FOUND");
  }

  // ---------- IDOR ----------

  @Test
  void should_return404AndKeepBobLoggedIn_when_anaRevokesBobsSession() throws Exception {
    HttpResponse<String> response =
        call("DELETE", SESSIONS + "/" + bob.sessionId(), anaLaptop.accessToken(), null);

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
    assertThat(refreshStatus(bob.refreshToken())).isEqualTo(200); // Bob never noticed
  }

  @Test
  void should_answerIdentically_when_sessionIsSomeoneElsesOrDoesNotExist() throws Exception {
    HttpResponse<String> bobs =
        call("DELETE", SESSIONS + "/" + bob.sessionId(), anaLaptop.accessToken(), null);
    HttpResponse<String> missing =
        call("DELETE", SESSIONS + "/" + UUID.randomUUID(), anaLaptop.accessToken(), null);

    // same status, code and text: Ana cannot learn that Bob's session exists (no enumeration)
    assertThat(bobs.statusCode()).isEqualTo(missing.statusCode()).isEqualTo(404);
    assertThat(jsonField(bobs.body(), "code")).isEqualTo(jsonField(missing.body(), "code"));
    assertThat(jsonField(bobs.body(), "detail")).isEqualTo(jsonField(missing.body(), "detail"));
  }

  @Test
  void should_return400ValidationFailed_when_sessionIdIsNotAUuid() throws Exception {
    HttpResponse<String> response =
        call("DELETE", SESSIONS + "/not-a-uuid", anaLaptop.accessToken(), null);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  // ---------- helpers ----------

  private String register() throws Exception {
    String email = "sessions-" + UUID.randomUUID() + "@example.com";
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Ana"}
            """
                .formatted(email, PASSWORD));
    assertThat(registered.statusCode()).isEqualTo(201);
    return email;
  }

  private Login login(String email, String userAgent) throws Exception {
    HttpResponse<String> response =
        call(
            "POST",
            "/api/v1/auth/login",
            null,
            """
            {"email": "%s", "password": "%s"}
            """
                .formatted(email, PASSWORD),
            "User-Agent",
            userAgent);
    assertThat(response.statusCode()).isEqualTo(200);
    String refreshToken = cookieValue(response, "rt");
    String sessionId =
        jdbc.queryForObject(
            "SELECT family_id::text FROM refresh_tokens WHERE token_hash = ?",
            String.class,
            sha256Hex(refreshToken));
    return new Login(jsonField(response.body(), "accessToken"), refreshToken, sessionId);
  }

  /** Refreshes and returns the NEW raw refresh token (the old one is used up). */
  private String refresh(String refreshToken) throws Exception {
    HttpResponse<String> response = postFromFrontend("/api/v1/auth/refresh", refreshToken);
    assertThat(response.statusCode()).isEqualTo(200);
    return cookieValue(response, "rt");
  }

  private int refreshStatus(String refreshToken) throws Exception {
    return postFromFrontend("/api/v1/auth/refresh", refreshToken).statusCode();
  }

  private static int countOf(String text, String part) {
    return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
  }

  private static String sha256Hex(String raw) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
  }
}
