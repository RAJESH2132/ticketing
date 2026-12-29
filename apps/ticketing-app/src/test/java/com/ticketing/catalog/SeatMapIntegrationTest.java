package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import com.ticketing.support.QueryCounter;
import com.ticketing.support.QueryCounter.Counted;
import jakarta.persistence.EntityManagerFactory;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T6: GET /api/v1/shows/{id}/seats (SPEC P1-T6, ADR-017). The whole seat map of one show,
 * grouped section → row → seat, with status and price; ETag from the show's seat-map version.
 *
 * <p>Body shape:
 *
 * <pre>
 * {"showId": "...", "sections": [
 *    {"name": "Balcony", "rows": [
 *       {"label": "A", "seats": [
 *          {"seatId": "...", "number": 1, "status": "AVAILABLE", "priceMinor": 300000}]}]}]}
 * </pre>
 *
 * <p>Shows are scheduled over HTTP, so their seats and their seat-map version row are created by
 * the real code. Seat changes (P1-T7 is not built yet) are simulated with SQL that does what a
 * booking will do: change the seat and bump the version in one statement batch.
 */
class SeatMapIntegrationTest extends PostgresIntegrationTest {

  private static final String EVENTS = "/api/v1/events";

  /** Stalls 2 x 3 (STANDARD) + Balcony 1 x 4 (PREMIUM) = 10 seats. */
  private static final String SMALL_HALL =
      """
      [{"name": "Stalls",  "rowCount": 2, "seatsPerRow": 3, "priceTier": "STANDARD"},
       {"name": "Balcony", "rowCount": 1, "seatsPerRow": 4, "priceTier": "PREMIUM"}]
      """;

  private static final String SMALL_HALL_PRICES =
      """
      [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"},
       {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "INR"}]
      """;

  /** 28 rows of 1 seat: labels A..Z, AA, AB. Text order would put AA between A and B. */
  private static final String LONG_HALL =
      """
      [{"name": "Long", "rowCount": 28, "seatsPerRow": 1, "priceTier": "STANDARD"}]
      """;

  private static final String STANDARD_PRICE =
      """
      [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"}]
      """;

  /** Gold 10 x 20 + Silver 40 x 50 + General 70 x 40 = 200 + 2,000 + 2,800 = 5,000 seats. */
  private static final String ARENA =
      """
      [{"name": "Gold",    "rowCount": 10, "seatsPerRow": 20, "priceTier": "VIP"},
       {"name": "Silver",  "rowCount": 40, "seatsPerRow": 50, "priceTier": "PREMIUM"},
       {"name": "General", "rowCount": 70, "seatsPerRow": 40, "priceTier": "STANDARD"}]
      """;

  private static final String ARENA_PRICES =
      """
      [{"tier": "VIP",      "priceMinor": 900000, "currency": "INR"},
       {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "INR"},
       {"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"}]
      """;

  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManagerFactory entityManagerFactory;

  private String aliceToken; // organizer who owns the events and venues made in these tests
  private String smallHall;

  @BeforeEach
  void organizerWithAVenue() throws Exception {
    aliceToken = tokenWithRoles("ORGANIZER");
    smallHall = createVenue(SMALL_HALL);
  }

  // ---------- grouping and order (ADR-017 5) ----------

  @Test
  void should_groupSeatsBySectionAndRowInOrder_when_showIsPublic() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);

    HttpResponse<String> response = seatMap(show, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    String body = response.body();
    assertThat((String) JsonPath.read(body, "$.showId")).isEqualTo(show);
    // sections by name, rows by label, seats by number
    assertThat((List<String>) JsonPath.read(body, "$.sections[*].name"))
        .containsExactly("Balcony", "Stalls");
    assertThat((List<String>) JsonPath.read(body, "$.sections[0].rows[*].label"))
        .containsExactly("A");
    assertThat((List<Integer>) JsonPath.read(body, "$.sections[0].rows[0].seats[*].number"))
        .containsExactly(1, 2, 3, 4);
    assertThat((List<String>) JsonPath.read(body, "$.sections[1].rows[*].label"))
        .containsExactly("A", "B");
    assertThat((List<Integer>) JsonPath.read(body, "$.sections[1].rows[1].seats[*].number"))
        .containsExactly(1, 2, 3);
    // every seat once, with its id, status and its section's tier price
    assertThat((List<String>) JsonPath.read(body, "$..seats[*].seatId"))
        .hasSize(10)
        .doesNotHaveDuplicates();
    assertThat((List<String>) JsonPath.read(body, "$..seats[*].status")).containsOnly("AVAILABLE");
    assertThat((List<Integer>) JsonPath.read(body, "$.sections[0]..priceMinor"))
        .containsOnly(300_000);
    assertThat((List<Integer>) JsonPath.read(body, "$.sections[1]..priceMinor"))
        .containsOnly(150_000);
  }

  @Test
  void should_putRowAaAfterRowZ_when_sectionHasMoreThan26Rows() throws Exception {
    String show = publicShow(createVenue(LONG_HALL), STANDARD_PRICE);

    List<String> labels = JsonPath.read(seatMap(show, null).body(), "$.sections[0].rows[*].label");

    assertThat(labels).hasSize(28);
    assertThat(labels.subList(24, 28)).containsExactly("Y", "Z", "AA", "AB");
    assertThat(labels.get(1)).isEqualTo("B"); // not "AA", as plain text order would give
  }

  @Test
  void should_showTheSeatIdsFromTheDatabase() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);

    List<String> ids = JsonPath.read(seatMap(show, null).body(), "$..seats[*].seatId");

    assertThat(ids).containsExactlyInAnyOrderElementsOf(seatIdsInDatabase(show));
  }

  // ---------- status accuracy after a seat changes (SPEC P1-T6 Tests) ----------

  @Test
  void should_showNewStatusesAndANewEtag_when_seatsAreHeldAndBooked() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);
    String before = etag(seatMap(show, null));

    changeSeat(show, "Stalls", "A", 2, "BOOKED");
    changeSeat(show, "Balcony", "A", 4, "HELD");
    HttpResponse<String> after = seatMap(show, null);

    assertThat(after.statusCode()).as(after.body()).isEqualTo(200);
    assertThat(etag(after)).isNotEqualTo(before);
    String body = after.body();
    assertThat(status(body, "Stalls", "A", 2)).isEqualTo("BOOKED");
    assertThat(status(body, "Balcony", "A", 4)).isEqualTo("HELD");
    assertThat(status(body, "Stalls", "A", 1)).isEqualTo("AVAILABLE");
    assertThat((List<String>) JsonPath.read(body, "$..seats[?(@.status == 'AVAILABLE')].seatId"))
        .hasSize(8);
  }

  @Test
  void should_onlyShowThisShowsSeats_when_anotherShowUsesTheSameVenue() throws Exception {
    String mine = publicShow(smallHall, SMALL_HALL_PRICES);
    String other = publicShow(smallHall, SMALL_HALL_PRICES);
    changeSeat(other, "Stalls", "A", 1, "BOOKED");

    String body = seatMap(mine, null).body();

    assertThat((List<String>) JsonPath.read(body, "$..seats[*].seatId")).hasSize(10);
    assertThat(status(body, "Stalls", "A", 1)).isEqualTo("AVAILABLE");
  }

  @Test
  void should_returnAnEmptyMapWithEtagZero_when_showHasNoSeatMap() throws Exception {
    // catalog-only seed data (ADR-016 8): a show written by SQL, with no seats and no version row
    String event = publishedEvent();
    String show = insertShowWithoutSeats(event, smallHall);

    HttpResponse<String> response = seatMap(show, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((List<?>) JsonPath.read(response.body(), "$.sections")).isEmpty();
    assertThat(etag(response)).isEqualTo("\"0\"");
  }

  // ---------- ETag and 304 (ADR-017 4) ----------

  @Test
  void should_sendEtagZero_when_noSeatHasChangedSinceTheShowWasScheduled() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);

    assertThat(etag(seatMap(show, null))).isEqualTo("\"0\"");
  }

  @Test
  void should_return304WithoutBody_when_ifNoneMatchIsTheCurrentEtag() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);
    String etag = etag(seatMap(show, null));

    HttpResponse<String> response = seatMap(show, null, "If-None-Match", etag);

    assertThat(response.statusCode()).isEqualTo(304);
    assertThat(response.body()).isEmpty();
    assertThat(etag(response)).isEqualTo(etag);
  }

  @Test
  void should_return200WithTheNewMap_when_ifNoneMatchIsAnOldEtag() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);
    String old = etag(seatMap(show, null));
    changeSeat(show, "Stalls", "B", 3, "BOOKED");

    HttpResponse<String> response = seatMap(show, null, "If-None-Match", old);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat(etag(response)).isEqualTo("\"1\"");
    assertThat(status(response.body(), "Stalls", "B", 3)).isEqualTo("BOOKED");
  }

  // ---------- who sees what (ADR-017 3, same rule as ADR-013) ----------

  @Test
  void should_return404_when_anonymousAsksForASeatMapOfADraftEvent() throws Exception {
    assertNotFound(seatMap(draftShow(), null));
  }

  @Test
  void should_return404_when_otherOrganizerAsksForASeatMapOfADraftEvent() throws Exception {
    assertNotFound(seatMap(draftShow(), tokenWithRoles("ORGANIZER")));
  }

  @Test
  void should_returnTheMap_when_ownerAsksForASeatMapOfADraftEvent() throws Exception {
    assertThat(seatMap(draftShow(), aliceToken).statusCode()).isEqualTo(200);
  }

  @Test
  void should_returnTheMap_when_adminAsksForASeatMapOfADraftEvent() throws Exception {
    assertThat(seatMap(draftShow(), tokenWithRoles("ADMIN")).statusCode()).isEqualTo(200);
  }

  @Test
  void should_returnTheMapToAnyone_when_eventIsCancelled() throws Exception {
    String event = publishedEvent();
    String show = scheduleShow(event, smallHall, SMALL_HALL_PRICES);
    transition(event, "cancel");

    assertThat(seatMap(show, null).statusCode()).isEqualTo(200);
  }

  @Test
  void should_return404_when_showDoesNotExist() throws Exception {
    assertNotFound(seatMap(UUID.randomUUID().toString(), null));
  }

  @Test
  void should_return400_when_showIdIsNotAUuid() throws Exception {
    HttpResponse<String> response = call("GET", "/api/v1/shows/not-a-uuid/seats", null, null);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
  }

  @Test
  void should_return401_when_tokenIsInvalidEvenOnAPublicMap() throws Exception {
    String show = publicShow(smallHall, SMALL_HALL_PRICES);

    assertThat(seatMap(show, "not.a.valid.token").statusCode()).isEqualTo(401);
  }

  // ---------- the acceptance rule: a 5,000-seat show in one seat query (SPEC P1-T6) ----------

  @Test
  void should_returnFiveThousandSeatsInThreeStatements_when_mapIsFetched() throws Exception {
    String show = publicShow(createVenue(ARENA), ARENA_PRICES);

    Counted<HttpResponse<String>> fetched =
        QueryCounter.count(entityManagerFactory, () -> seatMap(show, null));

    HttpResponse<String> response = fetched.result();
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((List<String>) JsonPath.read(response.body(), "$.sections[*].name"))
        .containsExactly("General", "Gold", "Silver");
    assertThat((List<?>) JsonPath.read(response.body(), "$..seats[*]")).hasSize(5_000);
    assertThat((List<?>) JsonPath.read(response.body(), "$.sections[2].rows[*]")).hasSize(40);
    // show + event (visibility), the version, ONE seat query; never one per section or row
    assertThat(fetched.statements()).as("SQL statements for a 200").isEqualTo(3);
  }

  @Test
  void should_skipTheSeatQuery_when_mapIsNotModified() throws Exception {
    String show = publicShow(createVenue(ARENA), ARENA_PRICES);
    String etag = etag(seatMap(show, null));

    Counted<HttpResponse<String>> fetched =
        QueryCounter.count(entityManagerFactory, () -> seatMap(show, null, "If-None-Match", etag));

    assertThat(fetched.result().statusCode()).isEqualTo(304);
    // show + event (visibility), the version; the 5,000-row query never runs
    assertThat(fetched.statements()).as("SQL statements for a 304").isEqualTo(2);
  }

  // ---------- helpers ----------

  private HttpResponse<String> seatMap(String show, String token, String... headers)
      throws Exception {
    return call("GET", "/api/v1/shows/" + show + "/seats", token, null, headers);
  }

  private static String etag(HttpResponse<String> response) {
    return response.headers().firstValue("ETag").orElseThrow(() -> new AssertionError("no ETag"));
  }

  private static String status(String body, String section, String row, int number) {
    List<String> found =
        JsonPath.read(
            body,
            "$.sections[?(@.name == '%s')].rows[?(@.label == '%s')].seats[?(@.number == %d)].status"
                .formatted(section, row, number));
    assertThat(found).as("seat %s %s%d", section, row, number).hasSize(1);
    return found.get(0);
  }

  private static void assertNotFound(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
  }

  /** What a P1-T7 booking will do: change one seat and bump the show's seat-map version. */
  private void changeSeat(String show, String section, String row, int number, String status) {
    UUID showId = UUID.fromString(show);
    int changed =
        jdbc.update(
            "UPDATE show_seats SET status = ?, version = version + 1"
                + " WHERE show_id = ? AND section_name = ? AND row_label = ? AND seat_number = ?",
            status,
            showId,
            section,
            row,
            number);
    assertThat(changed).as("seat %s %s%d", section, row, number).isEqualTo(1);
    jdbc.update(
        "UPDATE show_seat_maps SET version = version + 1, updated_at = now() WHERE show_id = ?",
        showId);
  }

  private List<String> seatIdsInDatabase(String show) {
    return jdbc.queryForList(
        "SELECT id::text FROM show_seats WHERE show_id = ?", String.class, UUID.fromString(show));
  }

  private String publicShow(String venue, String prices) throws Exception {
    return scheduleShow(publishedEvent(), venue, prices);
  }

  private String draftShow() throws Exception {
    return scheduleShow(draftEvent(), smallHall, SMALL_HALL_PRICES);
  }

  private String scheduleShow(String event, String venue, String prices) throws Exception {
    Instant startsAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofDays(30));
    String json =
        """
        {"venueId": "%s", "startsAt": "%s", "endsAt": "%s", "salesOpenAt": "%s", "prices": %s}
        """
            .formatted(
                venue,
                startsAt,
                startsAt.plus(Duration.ofHours(3)),
                Instant.now().truncatedTo(ChronoUnit.SECONDS),
                prices);
    HttpResponse<String> created = call("POST", EVENTS + "/" + event + "/shows", aliceToken, json);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private String insertShowWithoutSeats(String event, String venue) {
    UUID id = UUID.randomUUID();
    Instant startsAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofDays(30));
    jdbc.update(
        "INSERT INTO shows (id, event_id, venue_id, starts_at, ends_at, sales_open_at, status,"
            + " version, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, 'SCHEDULED', 0, now(), now())",
        id,
        UUID.fromString(event),
        UUID.fromString(venue),
        Timestamp.from(startsAt),
        Timestamp.from(startsAt.plus(Duration.ofHours(3))),
        Timestamp.from(startsAt.minus(Duration.ofDays(30))));
    return id.toString();
  }

  /** A DRAFT event owned by alice. Shows can be scheduled while the event is a draft. */
  private String draftEvent() throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            EVENTS,
            aliceToken,
            """
            {"title": "Seat Night", "description": "Pick your seat", "category": "MUSIC"}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private String publishedEvent() throws Exception {
    String event = draftEvent();
    transition(event, "publish");
    return event;
  }

  private void transition(String event, String action) throws Exception {
    HttpResponse<String> response =
        call("POST", EVENTS + "/" + event + "/" + action, aliceToken, null);
    assertThat(response.statusCode()).as(response.body()).isBetween(200, 299);
  }

  private String createVenue(String sectionsJson) throws Exception {
    String json =
        """
        {"name": "Hall %s", "city": "Pune", "address": "1 Main Road",
         "timezone": "Asia/Kolkata", "sections": %s}
        """
            .formatted(UUID.randomUUID(), sectionsJson);
    HttpResponse<String> created = call("POST", "/api/v1/venues", aliceToken, json);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }
}
