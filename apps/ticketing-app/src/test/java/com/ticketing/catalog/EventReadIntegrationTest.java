package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T5 5a: the public event detail (SPEC 6 "GET /events/{id}: public, ETag") and the generated
 * search vector (SPEC 5.1, 5.2). Decisions: ADR-013 (DRAFT only for owner/admin, 404 otherwise;
 * ETag "version" and 304; an invalid token on a public endpoint is 401).
 */
class EventReadIntegrationTest extends PostgresIntegrationTest {

  private static final String EVENTS = "/api/v1/events";

  @Autowired JdbcTemplate jdbc;

  private String aliceToken;

  @BeforeEach
  void organizer() throws Exception {
    aliceToken = tokenWithRoles("ORGANIZER");
  }

  // ---------- who sees what (ADR-013) ----------

  @Test
  void should_showPublishedEventToAnyone_when_noTokenIsSent() throws Exception {
    String id = createEvent("Coldplay Live", "Stadium tour");
    transition(id, "publish"); // version 0 → 1

    HttpResponse<String> response = get(id, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.id")).isEqualTo(id);
    assertThat((String) JsonPath.read(response.body(), "$.title")).isEqualTo("Coldplay Live");
    assertThat((String) JsonPath.read(response.body(), "$.description")).isEqualTo("Stadium tour");
    assertThat((String) JsonPath.read(response.body(), "$.category")).isEqualTo("MUSIC");
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("PUBLISHED");
    assertThat(etag(response)).isEqualTo("\"1\"");
  }

  @Test
  void should_showCancelledEventToAnyone_when_noTokenIsSent() throws Exception {
    String id = createEvent("Called Off", "Sorry");
    transition(id, "publish");
    transition(id, "cancel");

    HttpResponse<String> response = get(id, null);

    // ticket holders must be able to see the cancellation
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("CANCELLED");
  }

  @Test
  void should_return404_when_anonymousAsksForADraft() throws Exception {
    String id = createEvent("Secret Draft", "Not yet");

    HttpResponse<String> response = get(id, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
  }

  @Test
  void should_return404_when_otherOrganizerAsksForADraft() throws Exception {
    String id = createEvent("Secret Draft", "Not yet");

    HttpResponse<String> response = get(id, tokenWithRoles("ORGANIZER"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
  }

  @Test
  void should_showDraftToItsOwner_when_ownerSendsToken() throws Exception {
    String id = createEvent("My Draft", "Work in progress");

    HttpResponse<String> response = get(id, aliceToken);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("DRAFT");
    assertThat(etag(response)).isEqualTo("\"0\"");
  }

  @Test
  void should_showDraftToAdmin_when_eventBelongsToSomeoneElse() throws Exception {
    String id = createEvent("Their Draft", "x");

    HttpResponse<String> response = get(id, tokenWithRoles("ADMIN"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
  }

  @Test
  void should_answerDraftExactlyLikeMissingEvent_when_anonymousProbesIds() throws Exception {
    String draftId = createEvent("Hidden", "x");

    HttpResponse<String> draft = get(draftId, null);
    HttpResponse<String> missing = get(UUID.randomUUID().toString(), null);

    // same status and code: a stranger cannot tell whether a draft exists (no enumeration)
    assertThat(draft.statusCode()).isEqualTo(404).isEqualTo(missing.statusCode());
    assertThat(jsonField(draft.body(), "code")).isEqualTo(jsonField(missing.body(), "code"));
  }

  @Test
  void should_return400_when_idIsNotAUuid() throws Exception {
    HttpResponse<String> response = get("not-a-uuid", null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  @Test
  void should_return401_when_tokenIsInvalidEvenOnAPublicEndpoint() throws Exception {
    String id = createEvent("Public", "x");
    transition(id, "publish");

    HttpResponse<String> response = get(id, "not.a.valid.token");

    // never silently anonymous: the client must learn that its token is bad (ADR-013)
    assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
  }

  // ---------- ETag and 304 (ADR-013) ----------

  @Test
  void should_return304WithoutBody_when_ifNoneMatchIsTheCurrentEtag() throws Exception {
    String id = createEvent("Cached", "x");
    transition(id, "publish");

    HttpResponse<String> response =
        call("GET", EVENTS + "/" + id, null, null, "If-None-Match", "\"1\"");

    assertThat(response.statusCode()).isEqualTo(304);
    assertThat(response.body()).isEmpty();
    assertThat(etag(response)).isEqualTo("\"1\"");
  }

  @Test
  void should_return200WithNewEtag_when_eventChangedSinceClientsCopy() throws Exception {
    String id = createEvent("Old Title", "x");
    transition(id, "publish"); // version 1: the client caches this
    call(
        "PUT",
        EVENTS + "/" + id,
        aliceToken,
        """
        {"title": "New Title", "description": "x", "category": "MUSIC"}
        """,
        "If-Match",
        "\"1\""); // version 2

    HttpResponse<String> response =
        call("GET", EVENTS + "/" + id, null, null, "If-None-Match", "\"1\"");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(response.body(), "$.title")).isEqualTo("New Title");
    assertThat(etag(response)).isEqualTo("\"2\"");
  }

  // ---------- generated search vector and indexes (V10) ----------

  @Test
  void should_findEventByWordsOfTitleAndDescription_when_searchVectorIsGenerated()
      throws Exception {
    String id = createEvent("Coldplay Live", "An evening of running and singing");

    assertThat(matches(id, "coldplay")).isTrue(); // title
    assertThat(matches(id, "evening")).isTrue(); // description
    assertThat(matches(id, "run")).isTrue(); // stemming: "running" is stored as "run"
    assertThat(matches(id, "coldplay -tribute")).isTrue(); // web-search syntax
    assertThat(matches(id, "metallica")).isFalse();
  }

  @Test
  void should_updateSearchVector_when_titleChanges() throws Exception {
    String id = createEvent("Coldplay Live", "x");
    call(
        "PUT",
        EVENTS + "/" + id,
        aliceToken,
        """
        {"title": "Metallica Live", "description": "x", "category": "MUSIC"}
        """,
        "If-Match",
        "\"0\"");

    // Postgres recomputes a generated column on every UPDATE: no trigger, no Java code
    assertThat(matches(id, "metallica")).isTrue();
    assertThat(matches(id, "coldplay")).isFalse();
  }

  @Test
  void should_haveGinIndexOnSearchVectorAndIndexOnStatusAndCategory() {
    List<String> indexes =
        jdbc.queryForList(
            "SELECT indexdef FROM pg_indexes WHERE tablename = 'events'", String.class);

    assertThat(indexes).anyMatch(def -> def.contains("USING gin (search_vector)"));
    assertThat(indexes).anyMatch(def -> def.contains("(status, category)"));
  }

  // ---------- helpers ----------

  private HttpResponse<String> get(String id, String token) throws Exception {
    return call("GET", EVENTS + "/" + id, token, null);
  }

  private String createEvent(String title, String description) throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            EVENTS,
            aliceToken,
            """
            {"title": "%s", "description": "%s", "category": "MUSIC"}
            """
                .formatted(title, description));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private void transition(String id, String action) throws Exception {
    HttpResponse<String> response =
        call("POST", EVENTS + "/" + id + "/" + action, aliceToken, null);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
  }

  private boolean matches(String id, String query) {
    return jdbc.queryForObject(
        "SELECT search_vector @@ websearch_to_tsquery('english', ?) FROM events WHERE id = ?",
        Boolean.class,
        query,
        UUID.fromString(id));
  }

  private static String etag(HttpResponse<String> response) {
    return response
        .headers()
        .firstValue("ETag")
        .orElseThrow(() -> new AssertionError("No ETag header in: " + response.body()));
  }
}
