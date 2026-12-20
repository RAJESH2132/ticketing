package com.ticketing.catalog.internal.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "venue_sections")
public class VenueSection {

  @Id private UUID id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "venue_id")
  private Venue venue;

  private String name;
  private int rowCount;
  private int seatsPerRow;

  @Enumerated(EnumType.STRING)
  private PriceTier priceTier;

  private Instant createdAt;
  private Instant updatedAt;

  protected VenueSection() {}

  VenueSection(
      Venue venue, String name, int rowCount, int seatsPerRow, PriceTier priceTier, Instant now) {
    this.id = UUID.randomUUID();
    this.venue = venue;
    this.name = name;
    this.rowCount = rowCount;
    this.seatsPerRow = seatsPerRow;
    this.priceTier = priceTier;
    this.createdAt = now;
    this.updatedAt = now;
  }

  void detach() {
    this.venue = null;
  }

  public int capacity() {
    return rowCount * seatsPerRow;
  }

  public UUID getId() {
    return id;
  }

  public Venue getVenue() {
    return venue;
  }

  public String getName() {
    return name;
  }

  public int getRowCount() {
    return rowCount;
  }

  public int getSeatsPerRow() {
    return seatsPerRow;
  }

  public PriceTier getPriceTier() {
    return priceTier;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  // ← equality by id (SPEC 7.8), same pattern as UserIdentity
  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof VenueSection section && id.equals(section.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
