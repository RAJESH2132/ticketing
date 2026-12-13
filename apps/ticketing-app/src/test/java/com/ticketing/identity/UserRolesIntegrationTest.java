package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.identity.internal.application.SocialLoginService;
import com.ticketing.identity.internal.application.SocialLoginService.SocialProfile;
import com.ticketing.identity.internal.domain.Provider;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/**
 * P1-T3 part 3a: real roles. Roles live in user_roles (SPEC 5), every new user gets USER, the
 * access token's "roles" claim is read from the database, and Spring turns the claim into ROLE_*
 * authorities so that @PreAuthorize("hasRole('ADMIN')") can work in 3b.
 */
class UserRolesIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";

  @Autowired JdbcTemplate jdbc;
  @Autowired JwtDecoder jwtDecoder;
  @Autowired SocialLoginService socialLogin;

  /** ObjectProvider: a missing bean fails only the converter tests, not the whole class. */
  @Autowired ObjectProvider<JwtAuthenticationConverter> jwtAuthenticationConverter;

  // ---------- helpers ----------

  private String register(String email) throws Exception {
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Ana"}
            """
                .formatted(email, PASSWORD));
    assertThat(registered.statusCode()).isEqualTo(201);
    return jsonField(registered.body(), "id");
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

  private void grant(String userId, String role) {
    jdbc.update(
        "INSERT INTO user_roles (user_id, role) VALUES (?, ?)", UUID.fromString(userId), role);
  }

  private List<String> rolesInToken(String accessToken) {
    return jwtDecoder.decode(accessToken).getClaimAsStringList("roles");
  }

  private static String newEmail() {
    return "roles-" + UUID.randomUUID() + "@example.com";
  }

  // ---------- 1. every new user starts as USER ----------

  @Test
  void should_giveRoleUser_when_userRegistersWithPassword() throws Exception {
    String userId = register(newEmail());

    assertThat(rolesInDatabase(userId)).containsExactly("USER");
  }

  @Test
  void should_giveRoleUser_when_socialLoginCreatesNewUser() {
    String subject = "g-" + UUID.randomUUID();
    socialLogin.login(
        new SocialProfile(Provider.GOOGLE, subject, newEmail(), true, "Ana"), "127.0.0.1", "test");

    String userId =
        jdbc.queryForObject(
            "SELECT user_id::text FROM user_identities WHERE provider_subject = ?",
            String.class,
            subject);
    assertThat(rolesInDatabase(userId)).containsExactly("USER");
  }

  @Test
  void should_keepExactlyOneUserRole_when_socialLoginLinksToExistingUser() throws Exception {
    String email = newEmail();
    String userId = register(email); // already has USER

    // verified email → links to the existing user (ADR-007); must not grant USER a second time
    socialLogin.login(
        new SocialProfile(Provider.GOOGLE, "g-" + UUID.randomUUID(), email, true, "Ana"),
        "127.0.0.1",
        "test");

    assertThat(rolesInDatabase(userId)).containsExactly("USER");
  }

  // ---------- 2. the table protects itself ----------

  @Test
  void should_rejectUnknownRole_when_insertedIntoDatabase() throws Exception {
    String userId = register(newEmail());

    assertThatThrownBy(() -> grant(userId, "SUPERUSER"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectSameRoleTwice_when_insertedIntoDatabase() throws Exception {
    String userId = register(newEmail()); // has USER

    assertThatThrownBy(() -> grant(userId, "USER"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ---------- 3. the token carries the REAL roles ----------

  @Test
  void should_putRolesFromDatabaseInAccessToken_when_userHasSeveralRoles() throws Exception {
    String email = newEmail();
    String userId = register(email);
    grant(userId, "ADMIN");

    String token = jsonField(login(email).body(), "accessToken");

    assertThat(rolesInToken(token)).containsExactlyInAnyOrder("USER", "ADMIN");
  }

  @Test
  void should_showNewRoleOnlyInNextAccessToken_when_roleIsGrantedAfterLogin() throws Exception {
    String email = newEmail();
    String userId = register(email);
    HttpResponse<String> loggedIn = login(email);
    String oldToken = jsonField(loggedIn.body(), "accessToken");

    grant(userId, "ORGANIZER");
    HttpResponse<String> refreshed =
        postFromFrontend("/api/v1/auth/refresh", cookieValue(loggedIn, "rt"));

    assertThat(refreshed.statusCode()).isEqualTo(200);
    assertThat(rolesInToken(jsonField(refreshed.body(), "accessToken")))
        .containsExactlyInAnyOrder("USER", "ORGANIZER");
    // the price of stateless tokens: the old token still says USER until it expires (≤ 15 min)
    assertThat(rolesInToken(oldToken)).containsExactly("USER");
  }

  // ---------- 4. claim → Spring authorities ----------

  private List<String> authoritiesOf(Jwt jwt) {
    JwtAuthenticationConverter converter = jwtAuthenticationConverter.getIfAvailable();
    assertThat(converter)
        .as("a JwtAuthenticationConverter bean that reads the 'roles' claim")
        .isNotNull();
    // Spring Security 7 also adds FACTOR_* authorities that record HOW the caller proved who they
    // are (FACTOR_BEARER = a bearer token; used for multi-factor rules). They are not permissions
    // from our token, so these tests ignore them.
    return converter.convert(jwt).getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .filter(authority -> !authority.startsWith("FACTOR_"))
        .toList();
  }

  private static Jwt.Builder jwt() {
    return Jwt.withTokenValue("test-token")
        .header("alg", "RS256")
        .subject(UUID.randomUUID().toString())
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(60));
  }

  @Test
  void should_mapRolesClaimToRoleAuthorities_when_tokenIsConverted() {
    Jwt token = jwt().claim("roles", List.of("USER", "ORGANIZER")).claim("scope", "read").build();

    // ROLE_ prefix is what hasRole('ORGANIZER') looks for; "scope" must NOT grant anything
    assertThat(authoritiesOf(token)).containsExactlyInAnyOrder("ROLE_USER", "ROLE_ORGANIZER");
  }

  @Test
  void should_grantNoAuthorities_when_tokenHasNoRolesClaim() {
    Jwt token = jwt().claim("scope", "read").build();

    assertThat(authoritiesOf(token)).isEmpty();
  }
}
