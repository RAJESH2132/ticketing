package com.ticketing.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jayway.jsonpath.JsonPath;
import com.ticketing.booking.SeatInventory;
import com.ticketing.support.PostgresIntegrationTest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * P1-T4 4c: the OTHER half of "one transaction" (ADR-009). The show and its prices are inserted
 * first; then seat generation fails. Nothing may stay behind: no show without seats.
 *
 * <p>SeatInventory is replaced by a mock that always throws (its own rollback is proven in
 * SeatInventoryIntegrationTest). Own Spring context, because the bean differs.
 */
class ShowCreationRollbackIntegrationTest extends PostgresIntegrationTest {

  @MockitoBean SeatInventory seatInventory;

  @Autowired JdbcTemplate jdbc;

  @Test
  void should_leaveNoShowAndNoPrices_when_seatGenerationFails() throws Exception {
    when(seatInventory.generateSeats(any(), anyList()))
        .thenThrow(new IllegalStateException("seat generation failed"));
    String token = tokenWithRoles("ORGANIZER");
    String venueId = createVenue(token);
    String eventId = createEvent(token);
    Instant startsAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofDays(30));
    String show =
        """
        {"venueId": "%s", "startsAt": "%s", "endsAt": "%s", "salesOpenAt": "%s",
         "prices": [{"tier": "STANDARD", "priceMinor": 150000, "currency": "INR"}]}
        """
            .formatted(venueId, startsAt, startsAt.plus(Duration.ofHours(3)), startsAt);

    HttpResponse<String> response =
        call("POST", "/api/v1/events/" + eventId + "/shows", token, show);

    assertThat(response.statusCode()).as(response.body()).isEqualTo(500);
    verify(seatInventory).generateSeats(any(), anyList()); // it really got as far as the seats
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM shows WHERE event_id = ?",
                Integer.class,
                UUID.fromString(eventId)))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM show_pricing p JOIN shows s ON s.id = p.show_id"
                    + " WHERE s.event_id = ?",
                Integer.class,
                UUID.fromString(eventId)))
        .isZero();
  }

  private String createEvent(String token) throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            "/api/v1/events",
            token,
            """
            {"title": "Rollback Night", "description": "x", "category": "MUSIC"}
            """);
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }

  private String createVenue(String token) throws Exception {
    HttpResponse<String> created =
        call(
            "POST",
            "/api/v1/venues",
            token,
            """
            {"name": "Hall %s", "city": "Pune", "address": "1 Main Road", "timezone": "Asia/Kolkata",
             "sections": [{"name": "Stalls", "rowCount": 2, "seatsPerRow": 3, "priceTier": "STANDARD"}]}
            """
                .formatted(UUID.randomUUID()));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    return JsonPath.read(created.body(), "$.id");
  }
}
