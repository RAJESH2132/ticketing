package com.ticketing.catalog.internal.application;

import com.ticketing.catalog.internal.domain.Venue;
import com.ticketing.catalog.internal.infra.VenueRepository;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases for venues: create one (with its sections) and list all. */
@Service
public class VenueService {
  private final VenueRepository venues;
  private final Clock clock;

  VenueService(VenueRepository venues, Clock clock) {
    this.venues = venues;
    this.clock = clock;
  }

  /** One transaction: the venue and all its sections are saved together, or nothing is. */
  @Transactional
  public VenueView create(CreateVenueCommand command) {
    Venue venue =
        Venue.create(command.name(), command.city(), command.address(), command.timezone(), clock);
    for (CreateVenueCommand.Section s : command.sections()) {
      venue.addSection(s.name(), s.rowCount(), s.seatsPerRow(), s.priceTier(), clock);
    }
    venues.save(venue); // one save; cascade = ALL saves the sections too
    return VenueView.from(venue); // built INSIDE the transaction (sections are lazy)
  }

  /** readOnly: nothing is written, so Hibernate skips change tracking (dirty checking). */
  @Transactional(readOnly = true)
  public List<VenueView> list() {
    return venues.findAllWithSections().stream().map(VenueView::from).toList();
  }
}
