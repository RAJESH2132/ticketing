package com.ticketing.booking.internal.application;

import com.ticketing.booking.SeatBlock;
import com.ticketing.booking.SeatInventory;
import com.ticketing.booking.internal.domain.RowLabels;
import com.ticketing.booking.internal.domain.ShowSeat;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only writer of show_seats (ADR-009). Runs INSIDE the caller's transaction: MANDATORY fails
 * fast if there is none, so seats can never commit apart from their show.
 */
@Service
class JpaSeatInventory implements SeatInventory {
  private final EntityManager entityManager;

  JpaSeatInventory(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public int generateSeats(UUID showId, List<SeatBlock> blocks) {
    int created = 0;
    for (SeatBlock block : blocks) {
      for (int row = 0; row < block.rowCount(); row++) {
        String rowLabel = RowLabels.of(row); // 0 → A, 1 → B ...
        for (int seat = 1; seat <= block.seatsPerRow(); seat++) {
          // persist, NOT repository.save(): save() would SELECT each seat first (notes Q25.2)
          entityManager.persist(
              ShowSeat.available(showId, block.sectionName(), rowLabel, seat, block.priceMinor()));
          created++;
        }
      }
    }
    // Send the queued INSERTs now (in batches): any constraint error surfaces inside this call.
    entityManager.flush();
    return created;
  }
}
