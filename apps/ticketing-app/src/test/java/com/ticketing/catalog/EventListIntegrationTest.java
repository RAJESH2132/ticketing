package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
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
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T5 5b: GET /api/v1/events (SPEC 6, 7.2; ADR-015). Public list of PUBLISHED events with an
 * upcoming show; filters q, category, city, from, to; sort date | relevance; keyset cursor; ONE SQL
 * statement per page whatever the limit.
 *
 * <p>Test data is written straight with SQL (fast, and lets us create past shows). Every test uses
 * its own random city, and filters by it, so data from other tests never shows up.
 */
class EventListIntegrationTest extends PostgresIntegrationTest {

  private static final String EVENTS = "/api/v1/events";
  private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManagerFactory entityManagerFactory;

  private String city;
  private UUID hall;

  @BeforeEach
  void ownCityAndHall() {
    city = "City-" + UUID.randomUUID();
    hall = insertVenue("Main Hall", city);
  }

  // ---------- what is listed, in which order ----------

  @Test
  void should_listPublishedEventsSoonestShowFirst_when_noOtherFilter() throws Exception {
    UUID late = publishedEventWithShow("Late Gig", "MUSIC", days(3));
    UUID early = publishedEventWithShow("Early Gig", "MUSIC", days(1));
    UUID middle = publishedEventWithShow("Middle Gig", "COMEDY", days(2));

    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).containsExactly(early, middle, late);
    assertThat((String) JsonPath.read(response.body(), "$.items[0].title")).isEqualTo("Early Gig");
    assertThat((String) JsonPath.read(response.body(), "$.items[0].category")).isEqualTo("MUSIC");
    assertThat(Instant.parse(JsonPath.read(response.body(), "$.items[0].nextShow.startsAt")))
        .isEqualTo(days(1));
    assertThat((String) JsonPath.read(response.body(), "$.items[0].nextShow.venueName"))
        .isEqualTo("Main Hall");
    assertThat((String) JsonPath.read(response.body(), "$.items[0].nextShow.city")).isEqualTo(city);
    assertThat((String) JsonPath.read(response.body(), "$.items[0].nextShow.timezone"))
        .isEqualTo("Asia/Kolkata");
    assertThat(UUID.fromString(JsonPath.read(response.body(), "$.items[0].nextShow.showId")))
        .isNotNull();
    assertThat((Object) JsonPath.read(response.body(), "$.nextCursor")).isNull();
  }

  @Test
  void should_neverList_draftsCancelledEventsOrEventsWithoutAnUpcomingShow() throws Exception {
    UUID listed = publishedEventWithShow("Listed", "MUSIC", days(1));
    UUID draft = insertEvent("Draft", "x", "MUSIC", "DRAFT");
    insertShow(draft, hall, days(1), "SCHEDULED");
    UUID cancelledEvent = insertEvent("Cancelled Event", "x", "MUSIC", "CANCELLED");
    insertShow(cancelledEvent, hall, days(1), "SCHEDULED");
    UUID onlyPast = insertEvent("Only Past", "x", "MUSIC", "PUBLISHED");
    insertShow(onlyPast, hall, days(-1), "SCHEDULED");
    UUID onlyCancelledShow = insertEvent("Only Cancelled Show", "x", "MUSIC", "PUBLISHED");
    insertShow(onlyCancelledShow, hall, days(1), "CANCELLED");
    insertEvent("No Shows", "x", "MUSIC", "PUBLISHED");

    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(ids(response)).containsExactly(listed);
  }

  @Test
  void should_showSoonestUpcomingShowAsNextShow_when_eventHasSeveralShows() throws Exception {
    UUID event = insertEvent("Tour", "x", "MUSIC", "PUBLISHED");
    insertShow(event, hall, days(-1), "SCHEDULED"); // past: ignored
    insertShow(event, hall, days(5), "SCHEDULED");
    insertShow(event, hall, days(2), "ON_SALE");

    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(ids(response)).containsExactly(event); // once, not once per show
    assertThat(Instant.parse(JsonPath.read(response.body(), "$.items[0].nextShow.startsAt")))
        .isEqualTo(days(2));
  }

  @Test
  void should_returnEmptyPage_when_nothingMatches() throws Exception {
    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(ids(response)).isEmpty();
    assertThat((Object) JsonPath.read(response.body(), "$.nextCursor")).isNull();
  }

  // ---------- filters (ADR-015) ----------

  @Test
  void should_useShowInThatCityAsNextShow_when_cityFilterIsGiven() throws Exception {
    String otherCity = "City-" + UUID.randomUUID();
    UUID otherHall = insertVenue("Other Hall", otherCity);
    UUID event = insertEvent("Two Cities", "x", "MUSIC", "PUBLISHED");
    insertShow(event, otherHall, days(1), "SCHEDULED"); // sooner, but in the other city
    insertShow(event, hall, days(5), "SCHEDULED");

    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(ids(response)).containsExactly(event);
    assertThat(Instant.parse(JsonPath.read(response.body(), "$.items[0].nextShow.startsAt")))
        .isEqualTo(days(5));
    assertThat((String) JsonPath.read(response.body(), "$.items[0].nextShow.city")).isEqualTo(city);
  }

  @Test
  void should_listOnlyEventsWithAShowInTheRange_when_fromAndToAreGiven() throws Exception {
    publishedEventWithShow("Too Early", "MUSIC", days(1));
    UUID inRange = publishedEventWithShow("In Range", "MUSIC", days(10));
    publishedEventWithShow("Too Late", "MUSIC", days(20));

    HttpResponse<String> response =
        list("city=" + enc(city) + "&from=" + days(5) + "&to=" + days(15));

    assertThat(ids(response)).containsExactly(inRange);
  }

  @Test
  void should_listOnlyThatCategory_when_categoryIsGiven() throws Exception {
    publishedEventWithShow("Band", "MUSIC", days(1));
    UUID comedy = publishedEventWithShow("Stand-up", "COMEDY", days(2));

    HttpResponse<String> response = list("city=" + enc(city) + "&category=COMEDY");

    assertThat(ids(response)).containsExactly(comedy);
  }

  @Test
  void should_findByWordsAndCombineWithCategory_when_qIsGiven() throws Exception {
    UUID jazzMusic = insertEvent("Zebra Jazz Night", "Smooth sounds", "MUSIC", "PUBLISHED");
    insertShow(jazzMusic, hall, days(1), "SCHEDULED");
    UUID jazzComedy = insertEvent("Jazz Hands Comedy", "Laughs", "COMEDY", "PUBLISHED");
    insertShow(jazzComedy, hall, days(2), "SCHEDULED");
    publishedEventWithShow("Rock Gala", "MUSIC", days(3));

    HttpResponse<String> both = list("city=" + enc(city) + "&q=jazz");
    HttpResponse<String> musicOnly = list("city=" + enc(city) + "&q=jazz&category=MUSIC");

    assertThat(ids(both)).containsExactly(jazzMusic, jazzComedy);
    assertThat(ids(musicOnly)).containsExactly(jazzMusic);
  }

  @Test
  void should_rankTitleMatchesFirst_when_sortIsRelevance() throws Exception {
    UUID inDescription = insertEvent("Night Out", "Watch the zebra parade", "OTHER", "PUBLISHED");
    insertShow(inDescription, hall, days(1), "SCHEDULED"); // sooner, but weaker match
    UUID inTitle = insertEvent("Zebra Parade", "Annual event", "OTHER", "PUBLISHED");
    insertShow(inTitle, hall, days(5), "SCHEDULED");

    HttpResponse<String> byDate = list("city=" + enc(city) + "&q=zebra");
    HttpResponse<String> byRelevance = list("city=" + enc(city) + "&q=zebra&sort=relevance");

    assertThat(ids(byDate)).containsExactly(inDescription, inTitle);
    // title words carry weight A, description words weight B (V10)
    assertThat(ids(byRelevance)).containsExactly(inTitle, inDescription);
  }

  // ---------- cursor pagination (SPEC 7.2) ----------

  @Test
  void should_walkAllPagesWithoutGapsOrDuplicates_when_followingNextCursor() throws Exception {
    List<UUID> expected = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      expected.add(publishedEventWithShow("Event " + i, "MUSIC", days(i)));
    }

    List<UUID> seen = new ArrayList<>();
    String cursor = null;
    int pages = 0;
    do {
      HttpResponse<String> page =
          list("city=" + enc(city) + "&limit=2" + (cursor == null ? "" : "&cursor=" + enc(cursor)));
      assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
      seen.addAll(ids(page));
      cursor = JsonPath.read(page.body(), "$.nextCursor");
      pages++;
    } while (cursor != null);

    assertThat(pages).isEqualTo(3); // 2 + 2 + 1
    assertThat(seen).containsExactlyElementsOf(expected);
  }

  @Test
  void should_continueWhereItStopped_when_eventsAreInsertedBetweenPages() throws Exception {
    UUID first = publishedEventWithShow("First", "MUSIC", days(2));
    UUID second = publishedEventWithShow("Second", "MUSIC", days(3));
    UUID third = publishedEventWithShow("Third", "MUSIC", days(4));
    UUID fourth = publishedEventWithShow("Fourth", "MUSIC", days(5));

    HttpResponse<String> page1 = list("city=" + enc(city) + "&limit=2");
    // meanwhile a new event appears at the TOP (its show is sooner than all others)
    publishedEventWithShow("Newcomer", "MUSIC", days(1));
    String cursor = JsonPath.read(page1.body(), "$.nextCursor");
    HttpResponse<String> page2 = list("city=" + enc(city) + "&limit=2&cursor=" + enc(cursor));

    // offset pagination would now repeat "Second"; keyset continues after it
    assertThat(ids(page1)).containsExactly(first, second);
    assertThat(ids(page2)).containsExactly(third, fourth);
  }

  @Test
  void should_return20ItemsAndACursor_when_limitIsNotGiven() throws Exception {
    for (int i = 1; i <= 21; i++) {
      publishedEventWithShow("Event " + i, "MUSIC", days(i));
    }

    HttpResponse<String> response = list("city=" + enc(city));

    assertThat(ids(response)).hasSize(20);
    assertThat((String) JsonPath.read(response.body(), "$.nextCursor")).isNotBlank();
  }

  // ---------- bad input → 400 (ADR-015) ----------

  @ParameterizedTest(name = "limit={0}")
  @ValueSource(strings = {"0", "51", "-1", "abc"})
  void should_return400_when_limitIsOutOfRange(String limit) throws Exception {
    assertBadRequest(list("city=" + enc(city) + "&limit=" + limit));
  }

  @ParameterizedTest(name = "cursor={0}")
  @ValueSource(strings = {"not-base64!!", "aGVsbG8=", "e30="})
  void should_return400_when_cursorIsBroken(String cursor) throws Exception {
    assertBadRequest(list("city=" + enc(city) + "&cursor=" + enc(cursor)));
  }

  @Test
  void should_return400_when_cursorWasMadeForAnotherSort() throws Exception {
    for (int i = 1; i <= 3; i++) {
      publishedEventWithShow("Zebra " + i, "MUSIC", days(i));
    }
    String dateCursor =
        JsonPath.read(list("city=" + enc(city) + "&q=zebra&limit=1").body(), "$.nextCursor");

    assertBadRequest(
        list("city=" + enc(city) + "&q=zebra&sort=relevance&cursor=" + enc(dateCursor)));
  }

  @Test
  void should_return400_when_sortIsUnknown() throws Exception {
    assertBadRequest(list("city=" + enc(city) + "&sort=price"));
  }

  @Test
  void should_return400_when_sortIsRelevanceWithoutQ() throws Exception {
    assertBadRequest(list("city=" + enc(city) + "&sort=relevance"));
  }

  @Test
  void should_return401_when_tokenIsInvalidEvenOnAPublicList() throws Exception {
    HttpResponse<String> response =
        call("GET", EVENTS + "?city=" + enc(city), "not.a.valid.token", null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
  }

  // ---------- the acceptance rule: constant query count (SPEC P1-T5, ADR-014) ----------

  @ParameterizedTest(name = "limit={0}")
  @ValueSource(ints = {5, 20, 50})
  void should_runExactlyOneSqlStatement_whateverThePageSize(int limit) throws Exception {
    for (int i = 1; i <= 51; i++) {
      UUID event = insertEvent("Event " + i, "x", "MUSIC", "PUBLISHED");
      insertShow(event, hall, days(i), "SCHEDULED");
      insertShow(event, hall, days(i + 100), "SCHEDULED"); // a second show per event
    }
    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.setStatisticsEnabled(true);
    stats.clear();
    try {
      HttpResponse<String> response = list("city=" + enc(city) + "&limit=" + limit);

      assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
      assertThat(ids(response)).hasSize(limit);
      // the N+1 drill gave 1 + N; the projection must stay at 1 for 5, 20 and 50 rows
      assertThat(stats.getPrepareStatementCount()).as("SQL statements for one page").isEqualTo(1);
    } finally {
      stats.setStatisticsEnabled(false);
    }
  }

  // ---------- helpers ----------

  private HttpResponse<String> list(String query) throws Exception {
    return call("GET", EVENTS + "?" + query, null, null);
  }

  private static void assertBadRequest(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  private static List<UUID> ids(HttpResponse<String> response) {
    List<String> ids = JsonPath.read(response.body(), "$.items[*].id");
    return ids.stream().map(UUID::fromString).toList();
  }

  private static String enc(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static Instant days(int days) {
    return NOW.plus(Duration.ofDays(days));
  }

  private UUID publishedEventWithShow(String title, String category, Instant startsAt) {
    UUID event = insertEvent(title, "A great night out", category, "PUBLISHED");
    insertShow(event, hall, startsAt, "SCHEDULED");
    return event;
  }

  private UUID insertVenue(String name, String venueCity) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO venues (id, name, city, address, timezone, created_at, updated_at)"
            + " VALUES (?, ?, ?, '1 Main Road', 'Asia/Kolkata', now(), now())",
        id,
        name,
        venueCity);
    return id;
  }

  private UUID insertEvent(String title, String description, String category, String status) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO events (id, organizer_id, title, description, category, status, version,"
            + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 0, now(), now())",
        id,
        UUID.randomUUID(),
        title,
        description,
        category,
        status);
    return id;
  }

  private void insertShow(UUID event, UUID venue, Instant startsAt, String status) {
    jdbc.update(
        "INSERT INTO shows (id, event_id, venue_id, starts_at, ends_at, sales_open_at, status,"
            + " version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, now(), now())",
        UUID.randomUUID(),
        event,
        venue,
        Timestamp.from(startsAt),
        Timestamp.from(startsAt.plus(Duration.ofHours(3))),
        Timestamp.from(startsAt.minus(Duration.ofDays(30))),
        status);
  }
}
