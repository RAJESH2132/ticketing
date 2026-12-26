package com.ticketing.catalog.internal.application;

import com.ticketing.booking.SeatBlock;
import com.ticketing.booking.SeatInventory;
import com.ticketing.catalog.internal.domain.Event;
import com.ticketing.catalog.internal.domain.IllegalEventStateException;
import com.ticketing.catalog.internal.domain.InvalidShowException;
import com.ticketing.catalog.internal.domain.PriceTier;
import com.ticketing.catalog.internal.domain.Show;
import com.ticketing.catalog.internal.domain.Venue;
import com.ticketing.catalog.internal.domain.VenueSection;
import com.ticketing.catalog.internal.infra.EventRepository;
import com.ticketing.catalog.internal.infra.ShowRepository;
import com.ticketing.catalog.internal.infra.VenueRepository;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Schedules a show: the show, its prices and EVERY seat in one transaction (SPEC P1-T4, ADR-009).
 * If anything fails, nothing is left behind.
 */
@Service
public class ShowService {
  private final EventRepository events;
  private final VenueRepository venues;
  private final ShowRepository shows;
  private final SeatInventory seatInventory; // booking's public facade, never its internals
  private final Clock clock;

  ShowService(
      EventRepository events,
      VenueRepository venues,
      ShowRepository shows,
      SeatInventory seatInventory,
      Clock clock) {
    this.events = events;
    this.venues = venues;
    this.shows = shows;
    this.seatInventory = seatInventory;
    this.clock = clock;
  }

  @Transactional
  public ShowView schedule(UUID eventId, ScheduleShowCommand command, Caller caller) {
    // 1. someone else's event looks exactly like a missing one (ADR-008) → 404
    Event event =
        events
            .findById(eventId)
            .filter(e -> caller.admin() || e.isOwnedBy(caller.userId()))
            .orElseThrow(EventNotFoundException::new);

    // 2. no shows for a CANCELLED event → 409
    try {
      event.ensureAcceptsShows();
    } catch (IllegalEventStateException e) {
      throw new EventStateInvalidException(e.getMessage());
    }

    // 3. the venue named in the body → 400 VENUE_NOT_FOUND
    Venue venue = venues.findById(command.venueId()).orElseThrow(VenueNotFoundException::new);

    // 4. the show's own rules (times, prices) → 400
    Show show;
    try {
      show =
          Show.schedule(
              event.getId(),
              venue.getId(),
              command.startsAt(),
              command.endsAt(),
              command.salesOpenAt(),
              command.prices(),
              clock);
    } catch (InvalidShowException e) {
      throw new ShowRequestInvalidException(e.getMessage());
    }

    // 5. exactly one price for each tier the venue's sections use → else 400
    Set<PriceTier> venueTiers =
        venue.getSections().stream()
            .map(VenueSection::getPriceTier)
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(PriceTier.class)));
    if (!show.pricedTiers().equals(venueTiers)) {
      throw new ShowRequestInvalidException(
          "Give exactly one price for each tier of this venue: " + venueTiers);
    }

    // 6. save the show + its prices. save() returns the MANAGED copy: use that one (notes Q27.3)
    Show saved = shows.save(show);

    // 7. one block per section, priced by the section's tier for THIS show
    List<SeatBlock> blocks =
        venue.getSections().stream()
            .map(section ->
                new SeatBlock(
                    section.getName(),
                    section.getRowCount(),
                    section.getSeatsPerRow(),
                    saved.priceOf(section.getPriceTier())))
            .toList();

    // 8. booking writes every seat INSIDE this transaction (MANDATORY)
    int seatCount = seatInventory.generateSeats(saved.getId(), blocks);

    // 9. built inside the transaction (venue sections and prices are lazy)
    return ShowView.from(saved, venue.getTimezone().getId(), seatCount);
  }
}
