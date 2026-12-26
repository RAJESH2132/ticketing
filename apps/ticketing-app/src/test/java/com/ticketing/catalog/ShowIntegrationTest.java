package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T4 4c: POST /api/v1/events/{id}/shows creates the show, its prices and EVERY seat in one
 * transaction (SPEC P1-T4, ADR-009, ADR-012). Seat count = sections x rows x seats. The "5,000
 * seats well under a second" rule is checked through batching here and timed in the drill
 * (ADR-014).
 */
class ShowIntegrationTest extends PostgresIntegrationTest {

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

  private String aliceToken;
  private String smallHallId;

  @BeforeEach
  void organizerWithAVenue() throws Exception {
    aliceToken = tokenWithRoles("ORGANIZER");
    smallHallId = createVenue(aliceToken, SMALL_HALL);
  }

  // ---------- happy path ----------

  @Test
  void should_createShowWithPricesAndEverySeat_when_ownerSchedulesIt() throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response = schedule(aliceToken, eventId, validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    String showId = JsonPath.read(response.body(), "$.id");
    assertThat(response.headers().firstValue("Location")).hasValue("/api/v1/shows/" + showId);
    assertThat((String) JsonPath.read(response.body(), "$.eventId")).isEqualTo(eventId);
    assertThat((String) JsonPath.read(response.body(), "$.venueId")).isEqualTo(smallHallId);
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("SCHEDULED");
    assertThat((String) JsonPath.read(response.body(), "$.timezone")).isEqualTo("Asia/Kolkata");
    assertThat((Integer) JsonPath.read(response.body(), "$.seatCount")).isEqualTo(10);
    List<String> tiers = JsonPath.read(response.body(), "$.prices[*].tier");
    assertThat(tiers).containsExactlyInAnyOrder("STANDARD", "PREMIUM");

    // really written: 1 show, 2 prices, 10 seats with spreadsheet-style row labels
    assertThat(showsOfEvent(eventId)).isEqualTo(1);
    assertThat(pricesOfShow(showId)).isEqualTo(2);
    assertThat(seatNames(showId))
        .containsExactlyInAnyOrder(
            "Stalls-A1",
            "Stalls-A2",
            "Stalls-A3",
            "Stalls-B1",
            "Stalls-B2",
            "Stalls-B3",
            "Balcony-A1",
            "Balcony-A2",
            "Balcony-A3",
            "Balcony-A4");
    // each seat carries the price of its section's tier (copied at creation, ADR-009)
    assertThat(pricePerSection(showId))
        .containsExactlyInAnyOrderEntriesOf(Map.of("Stalls", 150_000L, "Balcony", 300_000L));
  }

  @Test
  void should_insertFiveThousandSeatsInBatches_when_arenaShowIsScheduled() throws Exception {
    String arenaId = createVenue(aliceToken, ARENA);
    String eventId = createEvent(aliceToken);
    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.setStatisticsEnabled(true);
    stats.clear();
    try {
      HttpResponse<String> response =
          schedule(
              aliceToken,
              eventId,
              showJson(arenaId, inDays(40), inDays(40, 3), now(), ARENA_PRICES));

      assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
      String showId = JsonPath.read(response.body(), "$.id");
      assertThat((Integer) JsonPath.read(response.body(), "$.seatCount")).isEqualTo(5_000);
      // seat count = sections x rows x seats (SPEC P1-T4 Tests)
      assertThat(seatsPerSection(showId))
          .containsExactlyInAnyOrderEntriesOf(
              Map.of("Gold", 200L, "Silver", 2_000L, "General", 2_800L));
      // ADR-014: assert the CAUSE of speed, not the clock. Batched: the seat INSERT is prepared
      // once and reused for every batch, so the whole request prepares a handful of statements
      // (load event, venue, sections; insert show, prices, seats). Without batching: over 5,000.
      // Timing lives in SeatBatchingDrillTest (-Ddrill=true) and the batch-inserts card.
      assertThat(stats.getPrepareStatementCount())
          .as("JDBC statements prepared for a 5,000-seat show")
          .isLessThan(50);
    } finally {
      stats.setStatisticsEnabled(false);
    }
  }

  @Test
  void should_acceptShow_when_eventIsAlreadyPublished() throws Exception {
    String eventId = createEvent(aliceToken);
    call("POST", EVENTS + "/" + eventId + "/publish", aliceToken, null);

    HttpResponse<String> response = schedule(aliceToken, eventId, validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  @Test
  void should_letAdminScheduleShow_when_eventBelongsToAnotherOrganizer() throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response =
        schedule(tokenWithRoles("ADMIN"), eventId, validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  @Test
  void should_ignoreIdAndStatusFromBody_when_clientSendsThem() throws Exception {
    String eventId = createEvent(aliceToken);
    String chosenId = UUID.randomUUID().toString();
    String body =
        """
        {"id": "%s", "status": "ON_SALE", "venueId": "%s", "startsAt": "%s", "endsAt": "%s",
         "salesOpenAt": "%s", "prices": %s}
        """
            .formatted(chosenId, smallHallId, inDays(30), inDays(30, 3), now(), SMALL_HALL_PRICES);

    HttpResponse<String> response = schedule(aliceToken, eventId, body);

    // mass assignment (SPEC 7.4): id and status are decided by the server only
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    assertThat((String) JsonPath.read(response.body(), "$.id")).isNotEqualTo(chosenId);
    assertThat((String) JsonPath.read(response.body(), "$.status")).isEqualTo("SCHEDULED");
  }

  // ---------- who may do it ----------

  @Test
  void should_return403_when_plainUserSchedulesShow() throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response = schedule(tokenWithRoles(), eventId, validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
    assertThat(jsonField(response.body(), "code")).isEqualTo("FORBIDDEN");
  }

  @Test
  void should_return404AndWriteNothing_when_otherOrganizerSchedulesShow() throws Exception {
    String eventId = createEvent(aliceToken);
    String bobToken = tokenWithRoles("ORGANIZER");

    HttpResponse<String> response = schedule(bobToken, eventId, validShow(smallHallId));

    // ADR-008: Bob cannot even learn that Alice's event exists
    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
    assertThat(showsOfEvent(eventId)).isZero();
  }

  @Test
  void should_return404_when_eventDoesNotExist() throws Exception {
    HttpResponse<String> response =
        schedule(aliceToken, UUID.randomUUID().toString(), validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
    assertThat(jsonField(response.body(), "code")).isEqualTo("NOT_FOUND");
  }

  // ---------- state and references ----------

  @Test
  void should_return409AndWriteNothing_when_eventIsCancelled() throws Exception {
    String eventId = createEvent(aliceToken);
    call("POST", EVENTS + "/" + eventId + "/cancel", aliceToken, null);

    HttpResponse<String> response = schedule(aliceToken, eventId, validShow(smallHallId));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
    assertThat(jsonField(response.body(), "code")).isEqualTo("EVENT_STATE_INVALID");
    assertThat(showsOfEvent(eventId)).isZero();
  }

  @Test
  void should_return400VenueNotFound_when_venueDoesNotExist() throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response =
        schedule(aliceToken, eventId, validShow(UUID.randomUUID().toString()));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VENUE_NOT_FOUND");
    assertThat(showsOfEvent(eventId)).isZero();
  }

  // ---------- times (ADR-012) ----------

  @Test
  void should_return400_when_showStartsInThePast() throws Exception {
    assertRejected(showJson(smallHallId, inDays(-1), inDays(-1, 3), inDays(-2), SMALL_HALL_PRICES));
  }

  @Test
  void should_return400_when_showEndsBeforeItStarts() throws Exception {
    assertRejected(showJson(smallHallId, inDays(30, 3), inDays(30), now(), SMALL_HALL_PRICES));
  }

  @Test
  void should_return400_when_salesOpenAfterTheShowStarts() throws Exception {
    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), inDays(31), SMALL_HALL_PRICES));
  }

  // ---------- prices (ADR-012) ----------

  @Test
  void should_return400_when_aTierUsedByTheVenueHasNoPrice() throws Exception {
    String onlyStandard =
        """
        [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"}]
        """;

    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), now(), onlyStandard));
  }

  @Test
  void should_return400_when_aTierIsPricedThatTheVenueDoesNotUse() throws Exception {
    String withVip =
        """
        [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"},
         {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "INR"},
         {"tier": "VIP",      "priceMinor": 900000, "currency": "INR"}]
        """;

    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), now(), withVip));
  }

  @Test
  void should_return400_when_sameTierIsPricedTwice() throws Exception {
    String twice =
        """
        [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"},
         {"tier": "STANDARD", "priceMinor": 170000, "currency": "INR"},
         {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "INR"}]
        """;

    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), now(), twice));
  }

  @Test
  void should_return400_when_priceIsZero() throws Exception {
    String free =
        """
        [{"tier": "STANDARD", "priceMinor": 0,      "currency": "INR"},
         {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "INR"}]
        """;

    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), now(), free));
  }

  @Test
  void should_return400_when_pricesUseDifferentCurrencies() throws Exception {
    String mixed =
        """
        [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"},
         {"tier": "PREMIUM",  "priceMinor": 3600,   "currency": "USD"}]
        """;

    assertRejected(showJson(smallHallId, inDays(30), inDays(30, 3), now(), mixed));
  }

  @Test
  void should_return400WithFields_when_requiredFieldsAreMissing() throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response = schedule(aliceToken, eventId, "{}");

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    List<String> fields = JsonPath.read(response.body(), "$.errors[*].field");
    assertThat(fields).contains("venueId", "startsAt", "endsAt", "salesOpenAt", "prices");
  }

  @Test
  void should_return400WithField_when_currencyIsLowercase() throws Exception {
    String eventId = createEvent(aliceToken);
    String lowercase =
        """
        [{"tier": "STANDARD", "priceMinor": 150000, "currency": "inr"},
         {"tier": "PREMIUM",  "priceMinor": 300000, "currency": "inr"}]
        """;

    HttpResponse<String> response =
        schedule(
            aliceToken,
            eventId,
            showJson(smallHallId, inDays(30), inDays(30, 3), now(), lowercase));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    List<String> fields = JsonPath.read(response.body(), "$.errors[*].field");
    assertThat(fields).contains("prices[0].currency");
  }

  // ---------- the database is the last line of defence (V8 constraints) ----------

  @Test
  void should_rejectUnknownShowStatus_when_writtenStraightToDatabase() throws Exception {
    String showId = scheduledShowId();

    assertThatThrownBy(() ->
            jdbc.update(
                "UPDATE shows SET status = 'SOLD_OUT' WHERE id = ?", UUID.fromString(showId)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectShowThatEndsWhenItStarts_when_writtenStraightToDatabase() throws Exception {
    String showId = scheduledShowId();

    assertThatThrownBy(() ->
            jdbc.update(
                "UPDATE shows SET ends_at = starts_at WHERE id = ?", UUID.fromString(showId)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectNonPositivePrice_when_writtenStraightToDatabase() throws Exception {
    String showId = scheduledShowId();

    assertThatThrownBy(() ->
            jdbc.update(
                "UPDATE show_pricing SET price_minor = 0 WHERE show_id = ?",
                UUID.fromString(showId)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectShowOfMissingEvent_when_writtenStraightToDatabase() {
    // shows → events and shows → venues are real FKs: same module (catalog)
    assertThatThrownBy(() ->
            jdbc.update(
                "INSERT INTO shows (id, event_id, venue_id, starts_at, ends_at, sales_open_at,"
                    + " status, version, created_at, updated_at) VALUES (?, ?, ?, now() + interval"
                    + " '30 days', now() + interval '31 days', now(), 'SCHEDULED', 0, now(), now())",
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.fromString(smallHallId)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ---------- helpers ----------

  private HttpResponse<String> schedule(String token, String eventId, String json)
      throws Exception {
    return call("POST", EVENTS + "/" + eventId + "/shows", token, json);
  }

  /** Every 400 for a bad time or price: status, code, and nothing written. */
  private void assertRejected(String json) throws Exception {
    String eventId = createEvent(aliceToken);

    HttpResponse<String> response = schedule(aliceToken, eventId, json);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    assertThat(showsOfEvent(eventId)).isZero();
  }

  private String scheduledShowId() throws Exception {
    HttpResponse<String> created =
        schedule(aliceToken, createEvent(aliceToken), validShow(smallHallId));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private String createEvent(String token) throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            EVENTS,
            token,
            """
            {"title": "Show Night", "description": "A great night out", "category": "MUSIC"}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private String createVenue(String token, String sectionsJson) throws Exception {
    String json =
        """
        {"name": "Hall %s", "city": "Pune", "address": "1 Main Road",
         "timezone": "Asia/Kolkata", "sections": %s}
        """
            .formatted(UUID.randomUUID(), sectionsJson);
    HttpResponse<String> created = call("POST", "/api/v1/venues", token, json);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  /** Starts in 30 days, lasts 3 hours, sales already open; prices for the small hall. */
  private static String validShow(String venueId) {
    return showJson(venueId, inDays(30), inDays(30, 3), now(), SMALL_HALL_PRICES);
  }

  private static String showJson(
      String venueId, Instant startsAt, Instant endsAt, Instant salesOpenAt, String pricesJson) {
    return """
    {"venueId": "%s", "startsAt": "%s", "endsAt": "%s", "salesOpenAt": "%s", "prices": %s}
    """
        .formatted(venueId, startsAt, endsAt, salesOpenAt, pricesJson);
  }

  private static Instant now() {
    return Instant.now().truncatedTo(ChronoUnit.SECONDS);
  }

  private static Instant inDays(int days) {
    return now().plus(Duration.ofDays(days));
  }

  private static Instant inDays(int days, int plusHours) {
    return inDays(days).plus(Duration.ofHours(plusHours));
  }

  private int showsOfEvent(String eventId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM shows WHERE event_id = ?", Integer.class, UUID.fromString(eventId));
  }

  private int pricesOfShow(String showId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM show_pricing WHERE show_id = ?",
        Integer.class,
        UUID.fromString(showId));
  }

  private List<String> seatNames(String showId) {
    return jdbc.queryForList(
        "SELECT section_name || '-' || row_label || seat_number FROM show_seats WHERE show_id = ?",
        String.class,
        UUID.fromString(showId));
  }

  private Map<String, Long> pricePerSection(String showId) {
    return twoColumns(
        "SELECT DISTINCT section_name AS k, price_minor AS v FROM show_seats WHERE show_id = ?",
        showId);
  }

  private Map<String, Long> seatsPerSection(String showId) {
    return twoColumns(
        "SELECT section_name AS k, count(*) AS v FROM show_seats WHERE show_id = ?"
            + " GROUP BY section_name",
        showId);
  }

  private Map<String, Long> twoColumns(String sql, String showId) {
    return jdbc.queryForList(sql, UUID.fromString(showId)).stream()
        .collect(
            Collectors.toMap(
                row -> (String) row.get("k"), row -> ((Number) row.get("v")).longValue()));
  }
}
