package com.ticketing.catalog.internal.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * One performance of an event at a venue at a time. Its own aggregate: it points at the event and
 * the venue BY ID (no @ManyToOne), so loading a show never drags the event in. Prices are value
 * objects stored in show_pricing.
 */
@Entity
@Table(name = "shows")
public class Show {

  /** ISO 4217 shape: three capital letters, e.g. INR. */
  private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

  @Id private UUID id;

  private UUID eventId;
  private UUID venueId;
  private Instant startsAt;
  private Instant endsAt;
  private Instant salesOpenAt;

  @Enumerated(EnumType.STRING)
  private ShowStatus status;

  @Version private long version;

  private Instant createdAt;
  private Instant updatedAt;

  /** Rows of show_pricing. Saved and deleted with the show; no repository of their own. */
  @ElementCollection
  @CollectionTable(name = "show_pricing", joinColumns = @JoinColumn(name = "show_id"))
  private Set<ShowPrice> prices = new HashSet<>();

  /** For JPA only. */
  protected Show() {}

  /** The only way to make a show: every rule is checked before anything is created. */
  public static Show schedule(
      UUID eventId,
      UUID venueId,
      Instant startsAt,
      Instant endsAt,
      Instant salesOpenAt,
      List<ShowPrice> prices,
      Clock clock) {
    Instant now = Instant.now(clock);
    if (!startsAt.isAfter(now)) {
      throw new InvalidShowException("A show must start in the future.");
    }
    if (!endsAt.isAfter(startsAt)) {
      throw new InvalidShowException("A show must end after it starts.");
    }
    if (salesOpenAt.isAfter(startsAt)) {
      throw new InvalidShowException("Sales must open before the show starts.");
    }
    checkPrices(prices);

    Show show = new Show();
    show.id = UUID.randomUUID(); // made in Java → JDBC batching works
    show.eventId = eventId;
    show.venueId = venueId;
    show.startsAt = startsAt;
    show.endsAt = endsAt;
    show.salesOpenAt = salesOpenAt;
    show.status = ShowStatus.SCHEDULED;
    show.prices.addAll(prices);
    show.createdAt = now;
    show.updatedAt = now;
    return show;
  }

  private static void checkPrices(List<ShowPrice> prices) {
    if (prices.isEmpty()) {
      throw new InvalidShowException("A show needs at least one price.");
    }
    Set<PriceTier> seen = EnumSet.noneOf(PriceTier.class);
    for (ShowPrice price : prices) {
      if (!seen.add(price.tier())) {
        throw new InvalidShowException("Tier " + price.tier() + " is priced twice.");
      }
      if (price.priceMinor() <= 0) {
        throw new InvalidShowException("Prices must be above zero.");
      }
      if (price.currency() == null || !CURRENCY.matcher(price.currency()).matches()) {
        throw new InvalidShowException("A currency must be three capital letters, e.g. INR.");
      }
    }
    if (prices.stream().map(ShowPrice::currency).distinct().count() > 1) {
      throw new InvalidShowException("All prices of a show must use one currency.");
    }
  }

  /** The tiers this show has a price for. The service compares them with the venue's tiers. */
  public Set<PriceTier> pricedTiers() {
    return prices.stream()
        .map(ShowPrice::tier)
        .collect(Collectors.toCollection(() -> EnumSet.noneOf(PriceTier.class)));
  }

  /** Price of one tier, in minor units. Used to price every seat of that tier. */
  public long priceOf(PriceTier tier) {
    return prices.stream()
        .filter(price -> price.tier() == tier)
        .findFirst()
        .map(ShowPrice::priceMinor)
        .orElseThrow(() -> new IllegalArgumentException("No price for tier " + tier));
  }

  /** Read-only copy: nobody can add a price past the rules in schedule(). */
  public List<ShowPrice> getPrices() {
    return List.copyOf(prices);
  }

  public UUID getId() {
    return id;
  }

  public UUID getEventId() {
    return eventId;
  }

  public UUID getVenueId() {
    return venueId;
  }

  public Instant getStartsAt() {
    return startsAt;
  }

  public Instant getEndsAt() {
    return endsAt;
  }

  public Instant getSalesOpenAt() {
    return salesOpenAt;
  }

  public ShowStatus getStatus() {
    return status;
  }

  public long getVersion() {
    return version;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof Show show && id.equals(show.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
