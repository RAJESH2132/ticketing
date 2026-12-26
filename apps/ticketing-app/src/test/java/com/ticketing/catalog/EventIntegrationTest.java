package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * P1-T4 4b: events (SPEC 6 "POST, PUT /events": ORGANIZER (owner) or ADMIN, optimistic lock via
 * If-Match; "/publish, /cancel": state machine). Decisions: ADR-008 (IDOR → 404), ADR-011 (412 /
 * 428 / 409).
 *
 * <p>Version travels as a strong ETag: response {@code ETag: "0"}, request {@code If-Match: "0"}.
 */
class EventIntegrationTest extends PostgresIntegrationTest {

  private static final String EVENTS = "/api/v1/events";

  @Autowired JdbcTemplate jdbc;
  @Autowired JwtDecoder jwtDecoder;

  private String aliceToken; // organizer A
  private String bobToken; // organizer B

  @BeforeEach
  void twoOrganizers() throws Exception {
    aliceToken = tokenWithRoles("ORGANIZER");
    bobToken = tokenWithRoles("ORGANIZER");
  }

  // ---------- create ----------

  @Test
  void should_createDraftOwnedByCaller_when_organizerPostsValidEvent() throws Exception {
    HttpResponse<String> response = createEvent(aliceToken, eventJson("Coldplay Live"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    String id = JsonPath.read(response.body(), "$.id");
    assertThat(UUID.fromString(id)).isNotNull();
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("DRAFT");
    assertThat((String) JsonPath.read(response.body(), "$.organizerId")).isEqualTo(sub(aliceToken));
    assertThat((String) JsonPath.read(response.body(), "$.category")).isEqualTo("MUSIC");
    assertThat(etag(response)).isEqualTo("\"0\""); // version 0, as a strong ETag
    assertThat(statusInDatabase(id)).isEqualTo("DRAFT");
  }

  @Test
  void should_createEvent_when_adminPostsIt() throws Exception {
    HttpResponse<String> response = createEvent(tokenWithRoles("ADMIN"), eventJson("Admin Event"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  @Test
  void should_ignoreStatusOwnerAndIdFromBody_when_clientSendsThem() throws Exception {
    String chosenId = UUID.randomUUID().toString();
    String someoneElse = UUID.randomUUID().toString();
    String body =
        """
        {"id": "%s", "organizerId": "%s", "status": "PUBLISHED",
         "title": "Sneaky", "description": "x", "category": "MUSIC"}
        """
            .formatted(chosenId, someoneElse);

    HttpResponse<String> response = createEvent(aliceToken, body);

    // mass assignment (SPEC 7.4): id, owner and status are decided by the server only
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    assertThat((String) JsonPath.read(response.body(), "$.id")).isNotEqualTo(chosenId);
    assertThat((String) JsonPath.read(response.body(), "$.organizerId")).isEqualTo(sub(aliceToken));
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("DRAFT");
  }

  @Test
  void should_return400_when_titleIsBlank() throws Exception {
    HttpResponse<String> response =
        createEvent(
            aliceToken,
            """
            {"title": "  ", "description": "x", "category": "MUSIC"}
            """);

    assertValidationFailed(response, "title");
  }

  @Test
  void should_return400_when_categoryIsMissing() throws Exception {
    HttpResponse<String> response =
        createEvent(
            aliceToken,
            """
            {"title": "No category", "description": "x"}
            """);

    assertValidationFailed(response, "category");
  }

  @Test
  void should_return400_when_categoryIsUnknown() throws Exception {
    HttpResponse<String> response =
        createEvent(
            aliceToken,
            """
            {"title": "Food fest", "description": "x", "category": "FOOD"}
            """);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  @Test
  void should_return403_when_plainUserCreatesEvent() throws Exception {
    HttpResponse<String> response = createEvent(tokenWithRoles(), eventJson("Nope"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
    assertThat(jsonField(response.body(), "code")).isEqualTo("FORBIDDEN");
  }

  // ---------- update with If-Match (optimistic locking, ADR-011) ----------

  @Test
  void should_updateAndRaiseVersion_when_ownerSendsCurrentVersion() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response = update(aliceToken, id, "\"0\"", eventJson("New title"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.title")).isEqualTo("New title");
    assertThat(etag(response)).isEqualTo("\"1\"");
    assertThat(titleInDatabase(id)).isEqualTo("New title");
  }

  @Test
  void should_return412AndKeepFirstEdit_when_secondEditorSendsStaleVersion() throws Exception {
    String id = createdEventId(aliceToken);
    // Alice and a colleague (here: an ADMIN) both loaded version "0"
    String adminToken = tokenWithRoles("ADMIN");
    HttpResponse<String> first = update(aliceToken, id, "\"0\"", eventJson("Alice's edit"));

    HttpResponse<String> second = update(adminToken, id, "\"0\"", eventJson("Admin's edit"));

    // without the check, the second save would silently wipe the first: a LOST UPDATE
    assertThat(first.statusCode()).isEqualTo(200);
    assertThat(second.statusCode()).as(second.body()).isEqualTo(412);
    assertThat(jsonField(second.body(), "code")).isEqualTo("CONFLICT_VERSION");
    assertThat(titleInDatabase(id)).isEqualTo("Alice's edit");
  }

  @Test
  void should_return428AndChangeNothing_when_ifMatchIsMissing() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response =
        call("PUT", EVENTS + "/" + id, aliceToken, eventJson("No precondition"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(428);
    assertThat(jsonField(response.body(), "code")).isEqualTo("PRECONDITION_REQUIRED");
    assertThat(titleInDatabase(id)).isEqualTo("Original");
  }

  @Test
  void should_return400AndChangeNothing_when_updateBodyIsInvalid() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response =
        update(
            aliceToken,
            id,
            "\"0\"",
            """
            {"title": "", "description": "x", "category": "MUSIC"}
            """);

    assertValidationFailed(response, "title");
    assertThat(titleInDatabase(id)).isEqualTo("Original");
  }

  @Test
  void should_letAdminUpdate_when_eventBelongsToAnotherOrganizer() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response =
        update(tokenWithRoles("ADMIN"), id, "\"0\"", eventJson("Fixed by admin"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(titleInDatabase(id)).isEqualTo("Fixed by admin");
  }

  @Test
  void should_return409_when_cancelledEventIsEdited() throws Exception {
    String id = createdEventId(aliceToken);
    HttpResponse<String> cancelled = transition(aliceToken, id, "cancel");

    HttpResponse<String> response = update(aliceToken, id, etag(cancelled), eventJson("Too late"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
    assertThat(jsonField(response.body(), "code")).isEqualTo("EVENT_STATE_INVALID");
    assertThat(titleInDatabase(id)).isEqualTo("Original");
  }

  // ---------- IDOR (ADR-008): organizer B and organizer A's event → 404 ----------

  @Test
  void should_return404AndChangeNothing_when_otherOrganizerUpdatesEvent() throws Exception {
    String alicesEvent = createdEventId(aliceToken);

    HttpResponse<String> response = update(bobToken, alicesEvent, "\"0\"", eventJson("Hijacked"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
    assertThat(titleInDatabase(alicesEvent)).isEqualTo("Original");
  }

  @Test
  void should_answerExactlyLikeMissingEvent_when_otherOrganizerProbesAnId() throws Exception {
    String alicesEvent = createdEventId(aliceToken);

    HttpResponse<String> real = update(bobToken, alicesEvent, "\"0\"", eventJson("x"));
    HttpResponse<String> missing =
        update(bobToken, UUID.randomUUID().toString(), "\"0\"", eventJson("x"));

    // same status and same code: Bob cannot tell whether Alice's id exists (no enumeration)
    assertThat(real.statusCode()).isEqualTo(missing.statusCode()).isEqualTo(404);
    assertThat(jsonField(real.body(), "code")).isEqualTo(jsonField(missing.body(), "code"));
  }

  @Test
  void should_return404AndStayDraft_when_otherOrganizerPublishesEvent() throws Exception {
    String alicesEvent = createdEventId(aliceToken);

    HttpResponse<String> response = transition(bobToken, alicesEvent, "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(statusInDatabase(alicesEvent)).isEqualTo("DRAFT");
  }

  @Test
  void should_return404AndStayDraft_when_otherOrganizerCancelsEvent() throws Exception {
    String alicesEvent = createdEventId(aliceToken);

    HttpResponse<String> response = transition(bobToken, alicesEvent, "cancel");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(statusInDatabase(alicesEvent)).isEqualTo("DRAFT");
  }

  // ---------- state machine over HTTP ----------

  @Test
  void should_publishAndRaiseVersion_when_ownerPublishesDraft() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response = transition(aliceToken, id, "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("PUBLISHED");
    assertThat(etag(response)).isEqualTo("\"1\""); // a state change is a change: version + 1
    assertThat(statusInDatabase(id)).isEqualTo("PUBLISHED");
  }

  @Test
  void should_return412_when_editorStillHoldsVersionFromBeforePublish() throws Exception {
    String id = createdEventId(aliceToken);
    transition(aliceToken, id, "publish"); // version 0 → 1

    HttpResponse<String> response = update(aliceToken, id, "\"0\"", eventJson("Stale form"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(412);
  }

  @Test
  void should_return409_when_publishedEventIsPublishedAgain() throws Exception {
    String id = createdEventId(aliceToken);
    transition(aliceToken, id, "publish");

    HttpResponse<String> response = transition(aliceToken, id, "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
    assertThat(jsonField(response.body(), "code")).isEqualTo("EVENT_STATE_INVALID");
  }

  @Test
  void should_cancel_when_ownerCancelsPublishedEvent() throws Exception {
    String id = createdEventId(aliceToken);
    transition(aliceToken, id, "publish");

    HttpResponse<String> response = transition(aliceToken, id, "cancel");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(statusInDatabase(id)).isEqualTo("CANCELLED");
  }

  @Test
  void should_cancel_when_ownerCancelsDraft() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response = transition(aliceToken, id, "cancel");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(statusInDatabase(id)).isEqualTo("CANCELLED");
  }

  @Test
  void should_return409AndStayCancelled_when_cancelledEventIsPublished() throws Exception {
    String id = createdEventId(aliceToken);
    transition(aliceToken, id, "cancel");

    HttpResponse<String> response = transition(aliceToken, id, "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
    assertThat(jsonField(response.body(), "code")).isEqualTo("EVENT_STATE_INVALID");
    assertThat(statusInDatabase(id)).isEqualTo("CANCELLED");
  }

  @Test
  void should_letAdminPublish_when_eventBelongsToAnotherOrganizer() throws Exception {
    String id = createdEventId(aliceToken);

    HttpResponse<String> response = transition(tokenWithRoles("ADMIN"), id, "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
  }

  @Test
  void should_return400_when_idIsNotAUuid() throws Exception {
    HttpResponse<String> response = transition(aliceToken, "not-a-uuid", "publish");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  // ---------- the database is the last line of defence (V7 constraints) ----------

  @Test
  void should_rejectUnknownStatus_when_writtenStraightToDatabase() throws Exception {
    String id = createdEventId(aliceToken);

    assertThatThrownBy(() ->
            jdbc.update("UPDATE events SET status = 'ARCHIVED' WHERE id = ?", UUID.fromString(id)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectUnknownCategory_when_writtenStraightToDatabase() throws Exception {
    String id = createdEventId(aliceToken);

    assertThatThrownBy(() ->
            jdbc.update("UPDATE events SET category = 'FOOD' WHERE id = ?", UUID.fromString(id)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ---------- helpers ----------

  private HttpResponse<String> createEvent(String token, String json) throws Exception {
    return call("POST", EVENTS, token, json);
  }

  private HttpResponse<String> update(String token, String id, String ifMatch, String json)
      throws Exception {
    return call("PUT", EVENTS + "/" + id, token, json, "If-Match", ifMatch);
  }

  /** POST /events/{id}/publish or /cancel (no body). */
  private HttpResponse<String> transition(String token, String id, String action) throws Exception {
    return call("POST", EVENTS + "/" + id + "/" + action, token, null);
  }

  /** Creates an event titled "Original" and returns its id. */
  private String createdEventId(String token) throws Exception {
    HttpResponse<String> created = createEvent(token, eventJson("Original"));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private static String eventJson(String title) {
    return """
    {"title": "%s", "description": "A great night out", "category": "MUSIC"}
    """
        .formatted(title);
  }

  private static String etag(HttpResponse<String> response) {
    return response
        .headers()
        .firstValue("ETag")
        .orElseThrow(() -> new AssertionError("No ETag header in: " + response.body()));
  }

  /** The user id inside a token (its "sub" claim). */
  private String sub(String token) {
    return jwtDecoder.decode(token).getSubject();
  }

  private static void assertValidationFailed(HttpResponse<String> response, String... fields) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    List<String> errorFields = JsonPath.read(response.body(), "$.errors[*].field");
    assertThat(errorFields).contains(fields);
  }

  private String statusInDatabase(String id) {
    return jdbc.queryForObject(
        "SELECT status FROM events WHERE id = ?", String.class, UUID.fromString(id));
  }

  private String titleInDatabase(String id) {
    return jdbc.queryForObject(
        "SELECT title FROM events WHERE id = ?", String.class, UUID.fromString(id));
  }
}
