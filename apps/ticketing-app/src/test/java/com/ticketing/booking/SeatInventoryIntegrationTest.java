package com.ticketing.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.support.PostgresIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P1-T4 4c: the booking module's public facade for seat inventory (ADR-009). It writes one {@code
 * show_seats} row per physical seat, and only inside the CALLER's transaction
 * (Propagation.MANDATORY), so a show and its seats commit or roll back together.
 */
class SeatInventoryIntegrationTest extends PostgresIntegrationTest {

  /** 2 x 3 + 1 x 4 = 10 seats. */
  private static final List<SeatBlock> BLOCKS =
      List.of(new SeatBlock("Stalls", 2, 3, 150_000), new SeatBlock("Balcony", 1, 4, 300_000));

  @Autowired SeatInventory seatInventory;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcTemplate jdbc;

  @Test
  void should_createEverySeatAvailableWithItsPrice_when_calledInsideATransaction() {
    UUID showId = UUID.randomUUID();

    Integer created =
        new TransactionTemplate(transactionManager)
            .execute(status -> seatInventory.generateSeats(showId, BLOCKS));

    assertThat(created).isEqualTo(10);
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
    assertThat(pricePerSection(showId))
        .containsExactlyInAnyOrderEntriesOf(Map.of("Stalls", 150_000L, "Balcony", 300_000L));
    assertThat(
            jdbc.queryForList(
                "SELECT DISTINCT status FROM show_seats WHERE show_id = ?", String.class, showId))
        .containsExactly("AVAILABLE");
    assertThat(
            jdbc.queryForList(
                "SELECT DISTINCT version FROM show_seats WHERE show_id = ?", Long.class, showId))
        .containsExactly(0L);
  }

  @Test
  void should_failFastAndWriteNothing_when_calledWithoutATransaction() {
    UUID showId = UUID.randomUUID();

    // MANDATORY: seats must never commit on their own, apart from their show
    assertThatThrownBy(() -> seatInventory.generateSeats(showId, BLOCKS))
        .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(seatCount(showId)).isZero();
  }

  @Test
  void should_leaveNoSeats_when_callersTransactionRollsBack() {
    UUID showId = UUID.randomUUID();

    assertThatThrownBy(() ->
            new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                  seatInventory.generateSeats(showId, BLOCKS); // 10 rows written...
                  throw new IllegalStateException("boom after the seats"); // ...then a failure
                }))
        .hasMessage("boom after the seats");

    assertThat(seatCount(showId)).isZero(); // all or nothing
  }

  // ---------- the database is the last line of defence (V9 constraints) ----------

  @Test
  void should_rejectSameSeatTwice_when_writtenStraightToDatabase() {
    UUID showId = UUID.randomUUID();
    insertSeat(showId, "Stalls", "A", 1, "AVAILABLE");

    assertThatThrownBy(() -> insertSeat(showId, "Stalls", "A", 1, "AVAILABLE"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void should_rejectUnknownSeatStatus_when_writtenStraightToDatabase() {
    assertThatThrownBy(() -> insertSeat(UUID.randomUUID(), "Stalls", "A", 1, "SOLD"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  // ---------- helpers ----------

  private List<String> seatNames(UUID showId) {
    return jdbc.queryForList(
        "SELECT section_name || '-' || row_label || seat_number FROM show_seats WHERE show_id = ?",
        String.class,
        showId);
  }

  private Map<String, Long> pricePerSection(UUID showId) {
    return jdbc
        .queryForList(
            "SELECT DISTINCT section_name, price_minor FROM show_seats WHERE show_id = ?", showId)
        .stream()
        .collect(
            Collectors.toMap(
                row -> (String) row.get("section_name"),
                row -> ((Number) row.get("price_minor")).longValue()));
  }

  private int seatCount(UUID showId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM show_seats WHERE show_id = ?", Integer.class, showId);
  }

  private void insertSeat(UUID showId, String section, String row, int seat, String status) {
    jdbc.update(
        "INSERT INTO show_seats (id, show_id, section_name, row_label, seat_number, price_minor,"
            + " status, version) VALUES (?, ?, ?, ?, ?, 100, ?, 0)",
        UUID.randomUUID(),
        showId,
        section,
        row,
        seat,
        status);
  }
}
