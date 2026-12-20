package com.ticketing.catalog.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/**
 * P1-T4 4a: the Venue aggregate as plain Java (no Spring, no database, milliseconds to run). The
 * parent (Venue) owns its children (VenueSection) and keeps BOTH sides of the link in step; the
 * outside world can change sections only through the parent's methods.
 */
class VenueTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static Venue newVenue() {
    return Venue.create("City Hall", "Pune", "1 Main Road", ZoneId.of("Asia/Kolkata"), CLOCK);
  }

  // ---------- creation ----------

  @Test
  void should_haveIdAndTimestamps_when_created() {
    Venue venue = newVenue();

    // id known BEFORE any INSERT: this is what lets Hibernate batch inserts (card batch-inserts)
    assertThat(venue.getId()).isNotNull();
    assertThat(venue.getCreatedAt()).isEqualTo(NOW);
    assertThat(venue.getUpdatedAt()).isEqualTo(NOW);
    assertThat(venue.getTimezone()).isEqualTo(ZoneId.of("Asia/Kolkata"));
    assertThat(venue.getSections()).isEmpty();
  }

  @Test
  void should_giveEachVenueItsOwnId_when_twoAreCreated() {
    assertThat(newVenue().getId()).isNotEqualTo(newVenue().getId());
  }

  // ---------- both sides of the link ----------

  @Test
  void should_linkBothSides_when_sectionIsAdded() {
    Venue venue = newVenue();

    VenueSection stalls = venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);

    assertThat(venue.getSections()).containsExactly(stalls); // parent → child
    assertThat(stalls.getVenue()).isSameAs(venue); // child → parent (the owning side, has the FK)
    assertThat(stalls.getId()).isNotNull();
    assertThat(stalls.getCreatedAt()).isEqualTo(NOW);
  }

  @Test
  void should_unlinkBothSides_when_sectionIsRemoved() {
    Venue venue = newVenue();
    VenueSection stalls = venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);
    VenueSection balcony = venue.addSection("Balcony", 5, 12, PriceTier.PREMIUM, CLOCK);

    venue.removeSection(stalls);

    assertThat(venue.getSections()).containsExactly(balcony);
    assertThat(stalls.getVenue()).isNull(); // orphan: deleted at flush (orphanRemoval)
  }

  @Test
  void should_refuseChangesFromOutside_when_sectionsListIsRead() {
    Venue venue = newVenue();
    venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);

    // getSections().add(...) would set only ONE side of the link: forbidden by design
    assertThatThrownBy(() -> venue.getSections().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  // ---------- rules the parent enforces ----------

  @Test
  void should_sumRowsTimesSeats_when_capacityIsAsked() {
    Venue venue = newVenue();
    venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK); // 200
    venue.addSection("Balcony", 5, 12, PriceTier.PREMIUM, CLOCK); // 60

    assertThat(venue.capacity()).isEqualTo(260);
  }

  @Test
  void should_rejectSection_when_nameIsAlreadyUsedInThisVenue() {
    Venue venue = newVenue();
    venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);

    assertThatThrownBy(() -> venue.addSection("Stalls", 5, 12, PriceTier.PREMIUM, CLOCK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Stalls");
    assertThat(venue.getSections()).hasSize(1); // nothing half-added
  }

  @Test
  void should_rejectSection_when_rowsOrSeatsAreNotPositive() {
    Venue venue = newVenue();

    assertThatThrownBy(() -> venue.addSection("Stalls", 0, 20, PriceTier.STANDARD, CLOCK))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> venue.addSection("Stalls", 10, 0, PriceTier.STANDARD, CLOCK))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(venue.getSections()).isEmpty();
  }

  @Test
  void should_notBeEqual_when_twoSectionsHaveDifferentIds() {
    Venue venue = newVenue();
    VenueSection stalls = venue.addSection("Stalls", 10, 20, PriceTier.STANDARD, CLOCK);
    VenueSection balcony = venue.addSection("Balcony", 10, 20, PriceTier.STANDARD, CLOCK);

    // equals/hashCode by id (SPEC 7.8), not by fields: same sizes, still two sections
    assertThat(stalls).isNotEqualTo(balcony).isEqualTo(stalls);
  }
}
