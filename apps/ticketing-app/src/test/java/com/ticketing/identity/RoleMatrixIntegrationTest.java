package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T3 3b: the role-by-endpoint matrix (SPEC P1-T3 "Tests"). Every caller type × every endpoint →
 * the exact status. A new endpoint is not done until it has a row here (ADR-008: P1-T4 events,
 * P1-T7 bookings).
 *
 * <p>401 = we don't know you; 403 = we know you, your role may not; 2xx = allowed.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS) // one set of users + tokens for all cases
class RoleMatrixIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD = "correct horse battery";

  enum Caller {
    ANONYMOUS,
    USER,
    ORGANIZER,
    ADMIN
  }

  /** {target} is replaced by a real user's id at run time. */
  enum Endpoint {
    MY_PROFILE("GET", "/api/v1/users/me", null),
    GRANT_ROLE("POST", "/api/v1/admin/users/{target}/roles", "{\"role\": \"ORGANIZER\"}"),
    JWKS("GET", "/.well-known/jwks.json", null),
    MY_SESSIONS("GET", "/api/v1/users/me/sessions", null),
    // {random}: an id nobody owns → every logged-in caller gets 404, whatever the role (3c)
    REVOKE_SESSION("DELETE", "/api/v1/users/me/sessions/{random}", null),
    // P1-T4 4a: catalog
    LIST_VENUES("GET", "/api/v1/venues", null),
    CREATE_VENUE(
        "POST",
        "/api/v1/venues",
        """
        {"name": "Matrix Hall", "city": "Pune", "address": "1 Main Road",
         "timezone": "Asia/Kolkata",
         "sections": [{"name": "Stalls", "rowCount": 2, "seatsPerRow": 3, "priceTier": "STANDARD"}]}
        """),
    // P1-T4 4b: events. {random}: an event nobody owns → 404 for every role allowed to try
    CREATE_EVENT(
        "POST",
        "/api/v1/events",
        """
        {"title": "Matrix Event", "description": "x", "category": "MUSIC"}
        """),
    UPDATE_EVENT(
        "PUT",
        "/api/v1/events/{random}",
        """
        {"title": "Matrix Event", "description": "x", "category": "MUSIC"}
        """),
    PUBLISH_EVENT("POST", "/api/v1/events/{random}/publish", null),
    CANCEL_EVENT("POST", "/api/v1/events/{random}/cancel", null),
    // P1-T4 4c: a valid body, so validation passes and the missing event decides (404)
    SCHEDULE_SHOW(
        "POST",
        "/api/v1/events/{random}/shows",
        """
        {"venueId": "6f1c2a3b-0000-4000-8000-000000000001",
         "startsAt": "2099-01-20T13:30:00Z", "endsAt": "2099-01-20T16:30:00Z",
         "salesOpenAt": "2099-01-01T04:30:00Z",
         "prices": [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"}]}
        """),
    // P1-T5 5a: public detail; an id nobody has → 404 for everyone, anonymous included (ADR-013)
    GET_EVENT("GET", "/api/v1/events/{random}", null),
    // P1-T5 5b: public list (ADR-015)
    LIST_EVENTS("GET", "/api/v1/events", null),
    // P1-T5 5c: shows of an event; an id nobody has → 404 for everyone (ADR-016)
    LIST_SHOWS("GET", "/api/v1/events/{random}/shows", null),
    // P1-T6: seat map of a show; an id nobody has → 404 for everyone (ADR-017)
    SEAT_MAP("GET", "/api/v1/shows/{random}/seats", null);

    final String method;
    final String path;
    final String body;

    Endpoint(String method, String path, String body) {
      this.method = method;
      this.path = path;
      this.body = body;
    }
  }

  /** One matrix row: the expected status for ANONYMOUS, USER, ORGANIZER, ADMIN (in that order). */
  private static Stream<Arguments> row(
      Endpoint endpoint, int anonymous, int user, int org, int admin) {
    return Stream.of(
        Arguments.of(endpoint, Caller.ANONYMOUS, anonymous),
        Arguments.of(endpoint, Caller.USER, user),
        Arguments.of(endpoint, Caller.ORGANIZER, org),
        Arguments.of(endpoint, Caller.ADMIN, admin));
  }

  static Stream<Arguments> matrix() {
    return Stream.of(
            //  endpoint              ANONYMOUS  USER  ORGANIZER  ADMIN
            row(Endpoint.MY_PROFILE, 401, 200, 200, 200),
            row(Endpoint.GRANT_ROLE, 401, 403, 403, 204),
            row(Endpoint.JWKS, 200, 200, 200, 200),
            row(Endpoint.MY_SESSIONS, 401, 200, 200, 200),
            row(Endpoint.REVOKE_SESSION, 401, 404, 404, 404),
            row(Endpoint.LIST_VENUES, 200, 200, 200, 200),
            row(Endpoint.CREATE_VENUE, 401, 403, 201, 201),
            row(Endpoint.CREATE_EVENT, 401, 403, 201, 201),
            row(Endpoint.UPDATE_EVENT, 401, 403, 404, 404),
            row(Endpoint.PUBLISH_EVENT, 401, 403, 404, 404),
            row(Endpoint.CANCEL_EVENT, 401, 403, 404, 404),
            row(Endpoint.SCHEDULE_SHOW, 401, 403, 404, 404),
            row(Endpoint.GET_EVENT, 404, 404, 404, 404),
            row(Endpoint.LIST_EVENTS, 200, 200, 200, 200),
            row(Endpoint.LIST_SHOWS, 404, 404, 404, 404),
            row(Endpoint.SEAT_MAP, 404, 404, 404, 404))
        .flatMap(rows -> rows);
  }

  @Autowired JdbcTemplate jdbc;

  private final Map<Caller, String> tokens = new EnumMap<>(Caller.class);
  private String targetUserId;

  @BeforeAll
  void createOneUserPerRole() throws Exception {
    tokens.put(Caller.USER, tokenFor(registerWithRoles()));
    tokens.put(Caller.ORGANIZER, tokenFor(registerWithRoles("ORGANIZER")));
    tokens.put(Caller.ADMIN, tokenFor(registerWithRoles("ADMIN")));
    targetUserId = jsonField(register(newEmail()).body(), "id");
  }

  @ParameterizedTest(name = "{1} → {0} → {2}")
  @MethodSource("matrix")
  void should_returnExpectedStatus_when_callerCallsEndpoint(
      Endpoint endpoint, Caller caller, int expectedStatus) throws Exception {
    HttpResponse<String> response =
        call(
            endpoint.method,
            endpoint
                .path
                .replace("{target}", targetUserId)
                .replace("{random}", UUID.randomUUID().toString()),
            tokens.get(caller), // null for ANONYMOUS
            endpoint.body);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
    if (expectedStatus == 403) {
      assertThat(jsonField(response.body(), "code")).isEqualTo("FORBIDDEN"); // SPEC 7.1
    }
    if (expectedStatus == 404) {
      // OUR 404 (ownership), not Spring's "no such URL" 404, which has no code
      assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
    }
  }

  // ---------- helpers ----------

  private static String newEmail() {
    return "matrix-" + UUID.randomUUID() + "@example.com";
  }

  private HttpResponse<String> register(String email) throws Exception {
    HttpResponse<String> registered =
        postJson(
            "/api/v1/auth/register",
            """
            {"email": "%s", "password": "%s", "displayName": "Matrix"}
            """
                .formatted(email, PASSWORD));
    assertThat(registered.statusCode()).isEqualTo(201);
    return registered;
  }

  /** Registers a user (gets USER) and grants the extra roles straight in the database. */
  private String registerWithRoles(String... extraRoles) throws Exception {
    String email = newEmail();
    String userId = jsonField(register(email).body(), "id");
    for (String role : extraRoles) {
      jdbc.update(
          "INSERT INTO user_roles (user_id, role) VALUES (?, ?)", UUID.fromString(userId), role);
    }
    return email;
  }

  private String tokenFor(String email) throws Exception {
    HttpResponse<String> login =
        postJson(
            "/api/v1/auth/login",
            """
            {"email": "%s", "password": "%s"}
            """
                .formatted(email, PASSWORD));
    assertThat(login.statusCode()).isEqualTo(200);
    return jsonField(login.body(), "accessToken");
  }
}
