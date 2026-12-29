package com.ticketing.booking.internal.application;

import com.ticketing.booking.SeatMap;
import com.ticketing.booking.SeatMapReader;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads seat maps with DTO projections only: no ShowSeat entities, no dirty checking. */
@Service
class JpaSeatMapReader implements SeatMapReader {
  private final EntityManager entityManager;

  JpaSeatMapReader(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  @Transactional(readOnly = true)
  public long currentVersion(UUID showId) {
    return entityManager
        .createQuery("SELECT m.version FROM ShowSeatMap m WHERE m.showId = :showId", Long.class)
        .setParameter("showId", showId)
        .getResultStream()
        .findFirst()
        .orElse(0L); // no row: a seed show without seats (ADR-017 7)
  }

  @Override
  @Transactional(readOnly = true)
  public SeatMap read(UUID showId) {
    // length(rowLabel) first: as text "AA" < "B"; by length then text: A..Z, AA, AB (ADR-017 5)
    List<SeatMapRow> rows =
        entityManager
            .createQuery(
                """
                SELECT new com.ticketing.booking.internal.application.SeatMapRow(
                    s.id, s.sectionName, s.rowLabel, s.seatNumber, s.status, s.priceMinor)
                FROM ShowSeat s
                WHERE s.showId = :showId
                ORDER BY s.sectionName, length(s.rowLabel), s.rowLabel, s.seatNumber
                """,
                SeatMapRow.class)
            .setParameter("showId", showId)
            .getResultList();
    return new SeatMap(showId, group(rows));
  }

  /**
   * One pass over rows already sorted by section, row, seat: start a new section when the section
   * name changes, a new row when the row label changes. Never searches, never queries.
   */
  static List<SeatMap.Section> group(List<SeatMapRow> rows) {
    List<SeatMap.Section> sections = new ArrayList<>();
    List<SeatMap.Row> currentRows = null;
    List<SeatMap.Seat> currentSeats = null;
    String sectionName = null;
    String rowLabel = null;
    for (SeatMapRow row : rows) {
      if (!row.sectionName().equals(sectionName)) {
        sectionName = row.sectionName();
        currentRows = new ArrayList<>();
        sections.add(new SeatMap.Section(sectionName, currentRows));
        rowLabel = null; // row "A" of a new section is a new row
      }
      if (!row.rowLabel().equals(rowLabel)) {
        rowLabel = row.rowLabel();
        currentSeats = new ArrayList<>();
        currentRows.add(new SeatMap.Row(rowLabel, currentSeats));
      }
      currentSeats.add(
          new SeatMap.Seat(row.seatId(), row.seatNumber(), row.status().name(), row.priceMinor()));
    }
    return sections;
  }
}
