package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T4 4a: venues and their sections (SPEC 5.1 catalog, SPEC 6 "GET, POST /venues": public / ADMIN
 * or ORGANIZER). A venue is the parent, its sections are children saved with it (cascade). Every
 * failure path asserts status + code (SPEC 7.1) and that nothing was written.
 */
class VenueIntegrationTest extends PostgresIntegrationTest {

  private static final String VENUES = "/api/v1/venues";

  /** 10 x 20 + 5 x 12 = 260 seats. */
  private static final String TWO_SECTIONS =
      """
      [{"name": "Stalls",  "rowCount": 10, "seatsPerRow": 20, "priceTier": "STANDARD"},
       {"name": "Balcony", "rowCount": 5,  "seatsPerRow": 12, "priceTier": "PREMIUM"}]
      """;

  @Autowired JdbcTemplate jdbc;

  private String organizerToken;

  @BeforeEach
  void organizer() throws Exception {
    organizerToken = tokenWithRoles("ORGANIZER");
  }

  // ---------- happy path ----------

  @Test
  void should_createVenueWithItsSections_when_organizerPostsValidVenue() throws Exception {
    String name = uniqueName();

    HttpResponse<String> response = createVenue(organizerToken, venueJson(name, TWO_SECTIONS));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    String id = JsonPath.read(response.body(), "$.id");
    assertThat(UUID.fromString(id)).isNotNull(); // a UUID made by the application (SPEC 0.6)
    assertThat((String) JsonPath.read(response.body(), "$.name")).isEqualTo(name);
    assertThat((String) JsonPath.read(response.body(), "$.timezone")).isEqualTo("Asia/Kolkata");
    assertThat((Integer) JsonPath.read(response.body(), "$.capacity")).isEqualTo(260);
    List<String> sectionNames = JsonPath.read(response.body(), "$.sections[*].name");
    assertThat(sectionNames).containsExactlyInAnyOrder("Stalls", "Balcony");

    // children really saved, linked to their parent (cascade + owning side set)
    assertThat(sectionsInDatabase(id)).containsExactlyInAnyOrder("Stalls", "Balcony");
  }

  @Test
  void should_createVenue_when_adminPostsIt() throws Exception {
    String adminToken = tokenWithRoles("ADMIN");

    HttpResponse<String> response = createVenue(adminToken, venueJson(uniqueName(), TWO_SECTIONS));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
  }

  @Test
  void should_ignoreIdFromBody_when_clientSendsItsOwnId() throws Exception {
    String chosenId = UUID.randomUUID().toString(); // a client picking its own id
    String body =
        """
        {"id": "%s", "name": "%s", "city": "Pune", "address": "1 Main Road",
         "timezone": "Asia/Kolkata", "sections": %s}
        """
            .formatted(chosenId, uniqueName(), TWO_SECTIONS);

    HttpResponse<String> response = createVenue(organizerToken, body);

    // ids are made by the server only (mass assignment, SPEC 7.4)
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    assertThat((String) JsonPath.read(response.body(), "$.id")).isNotEqualTo(chosenId);
    assertThat(venueCountById(chosenId)).isZero();
  }

  @Test
  void should_listTheVenueWithItsSections_when_anonymousCallerGetsVenues() throws Exception {
    String id =
        JsonPath.read(
            createVenue(organizerToken, venueJson(uniqueName(), TWO_SECTIONS)).body(), "$.id");

    HttpResponse<String> response = get(VENUES); // public: no token

    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    List<Map<String, Object>> matches =
        JsonPath.read(response.body(), "$.items[?(@.id == '" + id + "')]");
    assertThat(matches).hasSize(1);
    List<String> sectionNames =
        JsonPath.read(response.body(), "$.items[?(@.id == '" + id + "')].sections[*].name");
    assertThat(sectionNames).containsExactlyInAnyOrder("Stalls", "Balcony");
  }

  @Test
  void should_returnPageEnvelopeWithNoNextCursor_when_anonymousCallerGetsVenues() throws Exception {
    HttpResponse<String> response = get(VENUES);

    // SPEC 7.2 shape from day one (ADR-010): {items, nextCursor}; null = "no further page"
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    assertThat((List<?>) JsonPath.read(response.body(), "$.items")).isNotNull();
    assertThat((Object) JsonPath.read(response.body(), "$.nextCursor")).isNull();
  }

  // ---------- failure paths: validation (400 VALIDATION_FAILED + which field) ----------

  @Test
  void should_return400AndSaveNothing_when_nameIsBlank() throws Exception {
    HttpResponse<String> response = createVenue(organizerToken, venueJson("  ", TWO_SECTIONS));

    assertValidationFailed(response, "name");
  }

  @Test
  void should_return400AndSaveNothing_when_timezoneIsNotARealZone() throws Exception {
    String name = uniqueName();
    String body =
        """
        {"name": "%s", "city": "Pune", "address": "1 Main Road",
         "timezone": "Mars/Olympus_Mons", "sections": %s}
        """
            .formatted(name, TWO_SECTIONS);

    HttpResponse<String> response = createVenue(organizerToken, body);

    assertValidationFailed(response, "timezone");
    assertThat(venueCountByName(name)).isZero();
  }

  @Test
  void should_return400AndSaveNothing_when_venueHasNoSections() throws Exception {
    String name = uniqueName();

    HttpResponse<String> response = createVenue(organizerToken, venueJson(name, "[]"));

    assertValidationFailed(response, "sections");
    assertThat(venueCountByName(name)).isZero();
  }

  @Test
  void should_return400ForEachBadField_when_sectionHasZeroRowsAndZeroSeats() throws Exception {
    String name = uniqueName();
    String badSection =
        """
        [{"name": "Stalls", "rowCount": 0, "seatsPerRow": 0, "priceTier": "STANDARD"}]
        """;

    HttpResponse<String> response = createVenue(organizerToken, venueJson(name, badSection));

    // nested validation (@Valid on the list): the field path names the element
    assertValidationFailed(response, "sections[0].rowCount", "sections[0].seatsPerRow");
    assertThat(venueCountByName(name)).isZero();
  }

  @Test
  void should_return400AndSaveNothing_when_twoSectionsHaveTheSameName() throws Exception {
    String name = uniqueName();
    String duplicate =
        """
        [{"name": "Stalls", "rowCount": 10, "seatsPerRow": 20, "priceTier": "STANDARD"},
         {"name": "Stalls", "rowCount": 5,  "seatsPerRow": 12, "priceTier": "PREMIUM"}]
        """;

    HttpResponse<String> response = createVenue(organizerToken, venueJson(name, duplicate));

    // a seat is identified by (show, section NAME, row, number): names must be unique per venue
    assertValidationFailed(response, "sections");
    assertThat(venueCountByName(name)).isZero();
  }

  @Test
  void should_return400_when_priceTierIsUnknown() throws Exception {
    String name = uniqueName();
    String goldTier =
        """
        [{"name": "Stalls", "rowCount": 10, "seatsPerRow": 20, "priceTier": "GOLD"}]
        """;

    HttpResponse<String> response = createVenue(organizerToken, venueJson(name, goldTier));

    // an enum value Jackson cannot read → our "unreadable body" mapping, not a 500
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    assertThat(venueCountByName(name)).isZero();
  }

  // ---------- failure paths: who may create ----------

  @Test
  void should_return403AndSaveNothing_when_plainUserCreatesVenue() throws Exception {
    String userToken = tokenWithRoles(); // USER only
    String name = uniqueName();

    HttpResponse<String> response = createVenue(userToken, venueJson(name, TWO_SECTIONS));

    assertThat(response.statusCode()).as(response.body()).isEqualTo(403);
    assertThat(jsonField(response.body(), "code")).isEqualTo("FORBIDDEN");
    assertThat(venueCountByName(name)).isZero();
  }

  @Test
  void should_return401AndSaveNothing_when_anonymousCallerCreatesVenue() throws Exception {
    String name = uniqueName();

    HttpResponse<String> response = createVenue(null, venueJson(name, TWO_SECTIONS));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(venueCountByName(name)).isZero();
  }

  // ---------- the database is the last line of defence (V6 constraints) ----------

  @Test
  void should_rejectSection_when_rowCountIsZeroInDatabase() {
    UUID venueId = insertVenueRow();

    assertThatThrownBy(() -> insertSectionRow(venueId, "Stalls", 0, 20, "STANDARD"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectSection_when_priceTierIsUnknownInDatabase() {
    UUID venueId = insertVenueRow();

    assertThatThrownBy(() -> insertSectionRow(venueId, "Stalls", 10, 20, "GOLD"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectSection_when_nameIsAlreadyUsedInSameVenueInDatabase() {
    UUID venueId = insertVenueRow();
    insertSectionRow(venueId, "Stalls", 10, 20, "STANDARD");

    assertThatThrownBy(() -> insertSectionRow(venueId, "Stalls", 5, 12, "PREMIUM"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_allowSameSectionName_when_venuesAreDifferent() {
    insertSectionRow(insertVenueRow(), "Stalls", 10, 20, "STANDARD");

    // "Stalls" in a second venue is fine: uniqueness is per venue, not global
    insertSectionRow(insertVenueRow(), "Stalls", 10, 20, "STANDARD");
  }

  @Test
  void should_rejectSection_when_venueDoesNotExist() {
    assertThatThrownBy(() -> insertSectionRow(UUID.randomUUID(), "Stalls", 10, 20, "STANDARD"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ---------- helpers ----------

  private HttpResponse<String> createVenue(String token, String json) throws Exception {
    return call("POST", VENUES, token, json);
  }

  private static String venueJson(String name, String sectionsJson) {
    return """
    {"name": "%s", "city": "Pune", "address": "1 Main Road",
     "timezone": "Asia/Kolkata", "sections": %s}
    """
        .formatted(name, sectionsJson);
  }

  private static String uniqueName() {
    return "Venue " + UUID.randomUUID();
  }

  private static void assertValidationFailed(HttpResponse<String> response, String... fields) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
    assertThat(jsonField(response.body(), "code")).isEqualTo("VALIDATION_FAILED");
    List<String> errorFields = JsonPath.read(response.body(), "$.errors[*].field");
    assertThat(errorFields).contains(fields);
  }

  private List<String> sectionsInDatabase(String venueId) {
    return jdbc.queryForList(
        "SELECT name FROM venue_sections WHERE venue_id = ?",
        String.class,
        UUID.fromString(venueId));
  }

  private int venueCountById(String id) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM venues WHERE id = ?", Integer.class, UUID.fromString(id));
  }

  private int venueCountByName(String name) {
    return jdbc.queryForObject("SELECT count(*) FROM venues WHERE name = ?", Integer.class, name);
  }

  private UUID insertVenueRow() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO venues (id, name, city, address, timezone, created_at, updated_at)"
            + " VALUES (?, ?, 'Pune', '1 Main Road', 'Asia/Kolkata', now(), now())",
        id,
        uniqueName());
    return id;
  }

  private void insertSectionRow(
      UUID venueId, String name, int rowCount, int seatsPerRow, String priceTier) {
    jdbc.update(
        "INSERT INTO venue_sections"
            + " (id, venue_id, name, row_count, seats_per_row, price_tier, created_at, updated_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, now(), now())",
        UUID.randomUUID(),
        venueId,
        name,
        rowCount,
        seatsPerRow,
        priceTier);
  }
}
