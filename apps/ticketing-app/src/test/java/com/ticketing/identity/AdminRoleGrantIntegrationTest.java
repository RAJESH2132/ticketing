package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * P1-T3 3b: the first ADMIN-only endpoint, POST /api/v1/admin/users/{id}/roles {"role": "..."} (how
 * someone becomes an ORGANIZER before P1-T4), plus mass assignment (SPEC 7.4: roles and status are
 * never bindable from request bodies).
 */
class AdminRoleGrantIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";

  @Autowired JdbcTemplate jdbc;
  @Autowired JwtDecoder jwtDecoder;

  private String adminToken;
  private String bobEmail;
  private String bobId;

  @BeforeEach
  void adminAndBob() throws Exception {
    String adminEmail = newEmail();
    String adminId = jsonField(register(adminEmail).body(), "id");
    jdbc.update(
        "INSERT INTO user_roles (user_id, role) VALUES (?, 'ADMIN')", UUID.fromString(adminId));
    adminToken = jsonField(login(adminEmail).body(), "accessToken");

    bobEmail = newEmail();
    bobId = jsonField(register(bobEmail).body(), "id");
  }

  private HttpResponse<String> grant(String token, String userId, String body) throws Exception {
    return call("POST", "/api/v1/admin/users/" + userId + "/roles", token, body);
  }

  // ---------- happy path ----------

  @Test
  void should_grantRole_when_adminGrantsIt() throws Exception {
    HttpResponse<String> response = grant(adminToken, bobId, "{\"role\": \"ORGANIZER\"}");

    assertThat(response.statusCode()).isEqualTo(204);
    assertThat(rolesInDatabase(bobId)).containsExactly("ORGANIZER", "USER");
  }

  @Test
  void should_showGrantedRoleInBobsNextToken_when_bobRefreshes() throws Exception {
    HttpResponse<String> bobLogin = login(bobEmail);

    grant(adminToken, bobId, "{\"role\": \"ORGANIZER\"}");
    HttpResponse<String> refreshed =
        postFromFrontend("/api/v1/auth/refresh", cookieValue(bobLogin, "rt"));

    assertThat(refreshed.statusCode()).isEqualTo(200);
    assertThat(
            jwtDecoder
                .decode(jsonField(refreshed.body(), "accessToken"))
                .getClaimAsStringList("roles"))
        .containsExactlyInAnyOrder("USER", "ORGANIZER");
  }

  @Test
  void should_return204AndKeepOneRow_when_roleIsGrantedTwice() throws Exception {
    grant(adminToken, bobId, "{\"role\": \"ORGANIZER\"}");

    HttpResponse<String> again = grant(adminToken, bobId, "{\"role\": \"ORGANIZER\"}");

    // granting is idempotent: "Bob is an ORGANIZER" is already true → no error, no second row
    assertThat(again.statusCode()).isEqualTo(204);
    assertThat(rolesInDatabase(bobId)).containsExactly("ORGANIZER", "USER");
  }

  // ---------- failure paths ----------

  @Test
  void should_return403ForbiddenAndChangeNothing_when_userCallsIt() throws Exception {
    String bobToken = jsonField(login(bobEmail).body(), "accessToken");

    // Bob tries to make HIMSELF an admin
    HttpResponse<String> response = grant(bobToken, bobId, "{\"role\": \"ADMIN\"}");

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(jsonField(response.body(), "code")).isEqualTo("FORBIDDEN");
    assertThat(rolesInDatabase(bobId)).containsExactly("USER"); // the method never ran
  }

  @Test
  void should_return404NotFound_when_userDoesNotExist() throws Exception {
    HttpResponse<String> response =
        grant(adminToken, UUID.randomUUID().toString(), "{\"role\": \"ORGANIZER\"}");

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
  }

  @Test
  void should_return400ValidationFailed_when_roleIsUnknown() throws Exception {
    HttpResponse<String> response = grant(adminToken, bobId, "{\"role\": \"SUPERUSER\"}");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    assertThat(rolesInDatabase(bobId)).containsExactly("USER");
  }

  @Test
  void should_return400ValidationFailed_when_roleIsMissing() throws Exception {
    HttpResponse<String> response = grant(adminToken, bobId, "{}");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  // ---------- mass assignment (SPEC 7.4) ----------

  @Test
  void should_ignoreRolesAndStatusInBody_when_someoneRegisters() throws Exception {
    String email = newEmail();
    String chosenId = UUID.randomUUID().toString(); // an attacker picking their own id

    HttpResponse<String> response =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Eve",
             "roles": ["ADMIN"], "status": "ACTIVE", "id": "%s"}
            """
                .formatted(email, PASSWORD, chosenId));

    // Either refusing the extra fields (400) or ignoring them (201) is safe. Using them is not.
    assertThat(response.statusCode()).isIn(201, 400);
    if (response.statusCode() == 201) {
      String userId = jsonField(response.body(), "id");
      assertThat(userId).isNotEqualTo(chosenId); // the server generates ids (SPEC 0.6)
      assertThat(rolesInDatabase(userId)).containsExactly("USER");
      String token = jsonField(login(email).body(), "accessToken");
      assertThat(jwtDecoder.decode(token).getClaimAsStringList("roles")).containsExactly("USER");
    }
  }

  // ---------- helpers ----------

  private static String newEmail() {
    return "admin-grant-" + UUID.randomUUID() + "@example.com";
  }

  private HttpResponse<String> register(String email) throws Exception {
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Bob"}
            """
                .formatted(email, PASSWORD));
    assertThat(registered.statusCode()).isEqualTo(201);
    return registered;
  }

  private HttpResponse<String> login(String email) throws Exception {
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

  private List<String> rolesInDatabase(String userId) {
    return jdbc.queryForList(
        "SELECT role FROM user_roles WHERE user_id = ? ORDER BY role",
        String.class,
        UUID.fromString(userId));
  }
}
