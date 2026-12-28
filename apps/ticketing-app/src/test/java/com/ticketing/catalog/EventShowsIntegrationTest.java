package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import com.ticketing.support.QueryCounter;
import com.ticketing.support.QueryCounter.Counted;
import jakarta.persistence.EntityManagerFactory;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T5 5c: GET /api/v1/events/{id}/shows (SPEC 6 "public / owner"; ADR-012, ADR-016). Upcoming
 * shows of every status, soonest first, with venue and prices; DRAFT events only for owner/admin;
 * keyset cursor; a constant 3 SQL statements per page.
 *
 * <p>The event is created over HTTP (so its owner is a real user with a token); shows, venues and
 * prices are written with SQL, which also allows past shows.
 */
class EventShowsIntegrationTest extends PostgresIntegrationTest {

  private static final String EVENTS = "/api/v1/events";
  private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManagerFactory entityManagerFactory;

  private String aliceToken; // organizer who owns the events made in these tests
  private UUID hall;

  @BeforeEach
  void organizerAndVenue() throws Exception {
    aliceToken = tokenWithRoles("ORGANIZER");
    hall = insertVenue("Main Hall", "City-" + UUID.randomUUID());
  }

  // ---------- what is listed, in which order (ADR-016 2, 4) ----------

  @Test
  void should_listUpcomingShowsSoonestFirstWithVenueAndPrices_when_eventIsPublished()
      throws Exception {
    UUID event = publishedEvent();
    UUID later = insertShow(event, hall, days(5), "SCHEDULED");
    UUID sooner = insertShow(event, hall, days(2), "ON_SALE");
    insertPrice(sooner, "VIP", 500_000);
    insertPrice(sooner, "STANDARD", 150_000);
    insertPrice(sooner, "PREMIUM", 300_000);

    HttpResponse<String> response = shows(event, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).containsExactly(sooner, later);
    String body = response.body();
    assertThat(Instant.parse(JsonPath.read(body, "$.items[0].startsAt"))).isEqualTo(days(2));
    assertThat(Instant.parse(JsonPath.read(body, "$.items[0].endsAt")))
        .isEqualTo(days(2).plus(Duration.ofHours(3)));
    assertThat(Instant.parse(JsonPath.read(body, "$.items[0].salesOpenAt")))
        .isEqualTo(days(2).minus(Duration.ofDays(30)));
    assertThat((String) JsonPath.read(body, "$.items[0].status")).isEqualTo("ON_SALE");
    assertThat(UUID.fromString(JsonPath.read(body, "$.items[0].venue.id"))).isEqualTo(hall);
    assertThat((String) JsonPath.read(body, "$.items[0].venue.name")).isEqualTo("Main Hall");
    assertThat((String) JsonPath.read(body, "$.items[0].venue.city")).startsWith("City-");
    assertThat((String) JsonPath.read(body, "$.items[0].venue.timezone")).isEqualTo("Asia/Kolkata");
    // cheapest first, whatever the insert order
    assertThat((List<String>) JsonPath.read(body, "$.items[0].prices[*].tier"))
        .containsExactly("STANDARD", "PREMIUM", "VIP");
    assertThat((Integer) JsonPath.read(body, "$.items[0].prices[0].priceMinor")).isEqualTo(150_000);
    assertThat((String) JsonPath.read(body, "$.items[0].prices[0].currency")).isEqualTo("INR");
    assertThat((List<?>) JsonPath.read(body, "$.items[1].prices")).isEmpty();
    assertThat((Object) JsonPath.read(body, "$.nextCursor")).isNull();
  }

  @Test
  void should_listCancelledShowsWithTheirStatusButNeverPastShows() throws Exception {
    UUID event = publishedEvent();
    insertShow(event, hall, days(-1), "SCHEDULED"); // past: never listed
    UUID cancelled = insertShow(event, hall, days(1), "CANCELLED");
    UUID scheduled = insertShow(event, hall, days(2), "SCHEDULED");

    HttpResponse<String> response = shows(event, null);

    // a buyer must see "cancelled", not a date that silently disappeared
    assertThat(ids(response)).containsExactly(cancelled, scheduled);
    assertThat((String) JsonPath.read(response.body(), "$.items[0].status")).isEqualTo("CANCELLED");
  }

  @Test
  void should_listOnlyThisEventsShows_when_otherEventsHaveShowsToo() throws Exception {
    UUID event = publishedEvent();
    UUID mine = insertShow(event, hall, days(1), "SCHEDULED");
    insertShow(publishedEvent(), hall, days(1), "SCHEDULED");

    assertThat(ids(shows(event, null))).containsExactly(mine);
  }

  @Test
  void should_returnEmptyPage_when_eventHasNoUpcomingShows() throws Exception {
    UUID event = publishedEvent();
    insertShow(event, hall, days(-3), "SCHEDULED");

    HttpResponse<String> response = shows(event, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).isEmpty();
    assertThat((Object) JsonPath.read(response.body(), "$.nextCursor")).isNull();
  }

  // ---------- who sees what (ADR-016 1, same rule as ADR-013) ----------

  @Test
  void should_listShowsToAnyone_when_eventIsCancelled() throws Exception {
    UUID event = publishedEvent();
    UUID show = insertShow(event, hall, days(1), "CANCELLED");
    transition(event, "cancel");

    HttpResponse<String> response = shows(event, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).containsExactly(show);
  }

  @Test
  void should_return404_when_anonymousAsksForShowsOfADraft() throws Exception {
    UUID draft = draftEvent();
    insertShow(draft, hall, days(1), "SCHEDULED");

    assertNotFound(shows(draft, null));
  }

  @Test
  void should_return404_when_otherOrganizerAsksForShowsOfADraft() throws Exception {
    UUID draft = draftEvent();
    insertShow(draft, hall, days(1), "SCHEDULED");

    assertNotFound(shows(draft, tokenWithRoles("ORGANIZER")));
  }

  @Test
  void should_listShowsOfADraft_when_ownerAsks() throws Exception {
    UUID draft = draftEvent();
    UUID show = insertShow(draft, hall, days(1), "SCHEDULED");

    HttpResponse<String> response = shows(draft, aliceToken);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).containsExactly(show);
  }

  @Test
  void should_listShowsOfADraft_when_adminAsks() throws Exception {
    UUID draft = draftEvent();
    UUID show = insertShow(draft, hall, days(1), "SCHEDULED");

    HttpResponse<String> response = shows(draft, tokenWithRoles("ADMIN"));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).containsExactly(show);
  }

  @Test
  void should_return404_when_eventDoesNotExist() throws Exception {
    assertNotFound(shows(UUID.randomUUID(), null));
  }

  @Test
  void should_return400_when_eventIdIsNotAUuid() throws Exception {
    HttpResponse<String> response = call("GET", EVENTS + "/not-a-uuid/shows", null, null);

    assertBadRequest(response);
  }

  @Test
  void should_return401_when_tokenIsInvalidEvenOnAPublicList() throws Exception {
    UUID event = publishedEvent();

    HttpResponse<String> response = shows(event, "not.a.valid.token");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
  }

  // ---------- cursor pagination (ADR-016 3, SPEC 7.2) ----------

  @Test
  void should_walkAllPagesWithoutGapsOrDuplicates_when_followingNextCursor() throws Exception {
    UUID event = publishedEvent();
    List<UUID> expected = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      expected.add(insertShow(event, hall, days(i), "SCHEDULED"));
    }

    List<UUID> seen = new ArrayList<>();
    String cursor = null;
    int pages = 0;
    do {
      HttpResponse<String> page =
          shows(event, null, "limit=2" + (cursor == null ? "" : "&cursor=" + enc(cursor)));
      assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
      seen.addAll(ids(page));
      cursor = JsonPath.read(page.body(), "$.nextCursor");
      pages++;
    } while (cursor != null);

    assertThat(pages).isEqualTo(3); // 2 + 2 + 1
    assertThat(seen).containsExactlyElementsOf(expected);
  }

  @Test
  void should_continueWhereItStopped_when_showsAreInsertedBetweenPages() throws Exception {
    UUID event = publishedEvent();
    UUID first = insertShow(event, hall, days(2), "SCHEDULED");
    UUID second = insertShow(event, hall, days(3), "SCHEDULED");
    UUID third = insertShow(event, hall, days(4), "SCHEDULED");

    HttpResponse<String> page1 = shows(event, null, "limit=2");
    insertShow(event, hall, days(1), "SCHEDULED"); // a new, sooner date appears at the top
    String cursor = JsonPath.read(page1.body(), "$.nextCursor");
    HttpResponse<String> page2 = shows(event, null, "limit=2&cursor=" + enc(cursor));

    assertThat(ids(page1)).containsExactly(first, second);
    assertThat(ids(page2)).containsExactly(third);
  }

  @Test
  void should_return20ShowsAndACursor_when_limitIsNotGiven() throws Exception {
    UUID event = publishedEvent();
    for (int i = 1; i <= 21; i++) {
      insertShow(event, hall, days(i), "SCHEDULED");
    }

    HttpResponse<String> response = shows(event, null);

    assertThat(ids(response)).hasSize(20);
    assertThat((String) JsonPath.read(response.body(), "$.nextCursor")).isNotBlank();
  }

  @ParameterizedTest(name = "limit={0}")
  @ValueSource(strings = {"0", "51", "-1", "abc"})
  void should_return400_when_limitIsOutOfRange(String limit) throws Exception {
    assertBadRequest(shows(publishedEvent(), null, "limit=" + limit));
  }

  @ParameterizedTest(name = "cursor={0}")
  @ValueSource(strings = {"not-base64!!", "aGVsbG8=", "e30="})
  void should_return400_when_cursorIsBroken(String cursor) throws Exception {
    assertBadRequest(shows(publishedEvent(), null, "cursor=" + enc(cursor)));
  }

  // ---------- the acceptance rule: constant query count (ADR-016 5) ----------

  @ParameterizedTest(name = "limit={0}")
  @ValueSource(ints = {5, 20, 50})
  void should_runExactlyThreeSqlStatements_whateverThePageSize(int limit) throws Exception {
    UUID event = publishedEvent();
    for (int i = 1; i <= 51; i++) {
      UUID show = insertShow(event, hall, days(i), "SCHEDULED");
      insertPrice(show, "STANDARD", 100_000);
      insertPrice(show, "VIP", 400_000);
    }

    Counted<HttpResponse<String>> page =
        QueryCounter.count(entityManagerFactory, () -> shows(event, null, "limit=" + limit));

    assertThat(page.result().statusCode()).as(page.result().body()).isEqualTo(200);
    assertThat(ids(page.result())).hasSize(limit);
    assertThat((List<?>) JsonPath.read(page.result().body(), "$.items[*].prices[*]"))
        .hasSize(limit * 2);
    // event (visibility) + shows with venues + prices of the whole page; never 1 + N
    assertThat(page.statements()).as("SQL statements for one page").isEqualTo(3);
  }

  // ---------- helpers ----------

  private HttpResponse<String> shows(UUID event, String token) throws Exception {
    return shows(event, token, "");
  }

  private HttpResponse<String> shows(UUID event, String token, String query) throws Exception {
    String path = EVENTS + "/" + event + "/shows" + (query.isEmpty() ? "" : "?" + query);
    return call("GET", path, token, null);
  }

  private static void assertNotFound(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
  }

  private static void assertBadRequest(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  private static List<UUID> ids(HttpResponse<String> response) {
    List<String> ids = JsonPath.read(response.body(), "$.items[*].showId");
    return ids.stream().map(UUID::fromString).toList();
  }

  private static String enc(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static Instant days(int days) {
    return NOW.plus(Duration.ofDays(days));
  }

  /** A DRAFT event owned by alice, made through the API so ownership is real. */
  private UUID draftEvent() throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            EVENTS,
            aliceToken,
            """
            {"title": "Tour", "description": "Many dates", "category": "MUSIC"}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return UUID.fromString(jsonField(created.body(), "id"));
  }

  private UUID publishedEvent() throws Exception {
    UUID event = draftEvent();
    transition(event, "publish");
    return event;
  }

  private void transition(UUID event, String action) throws Exception {
    HttpResponse<String> response =
        call("POST", EVENTS + "/" + event + "/" + action, aliceToken, null);
    assertThat(response.statusCode()).as(response.body()).isBetween(200, 299);
  }

  private UUID insertVenue(String name, String city) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO venues (id, name, city, address, timezone, created_at, updated_at)"
            + " VALUES (?, ?, ?, '1 Main Road', 'Asia/Kolkata', now(), now())",
        id,
        name,
        city);
    return id;
  }

  private UUID insertShow(UUID event, UUID venue, Instant startsAt, String status) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO shows (id, event_id, venue_id, starts_at, ends_at, sales_open_at, status,"
            + " version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, now(), now())",
        id,
        event,
        venue,
        Timestamp.from(startsAt),
        Timestamp.from(startsAt.plus(Duration.ofHours(3))),
        Timestamp.from(startsAt.minus(Duration.ofDays(30))),
        status);
    return id;
  }

  private void insertPrice(UUID show, String tier, long priceMinor) {
    jdbc.update(
        "INSERT INTO show_pricing (show_id, price_tier, price_minor, currency)"
            + " VALUES (?, ?, ?, 'INR')",
        show,
        tier,
        priceMinor);
  }
}
