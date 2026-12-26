package com.ticketing.catalog.internal.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "venues")
public class Venue {
  @Id private UUID id;
  private String name;
  private String city;
  private String address;
  private ZoneId timezone;
  private Instant createdAt;
  private Instant updatedAt;

  @OneToMany(
      mappedBy = "venue", // the link is owned by VenueSection.venue (it has the FK column)
      cascade = CascadeType.ALL, // save/delete the venue → same for its sections
      orphanRemoval = true, // a section taken out of the list is deleted
      fetch = FetchType.LAZY) // the default for @OneToMany; written to make it visible
  private List<VenueSection> sections = new ArrayList<>();

  protected Venue() {}

  public static Venue create(
      String name, String city, String address, ZoneId timezone, Clock clock) {
    Venue venue = new Venue();
    venue.id = UUID.randomUUID();
    venue.name = name;
    venue.city = city;
    venue.address = address;
    venue.timezone = timezone;
    venue.createdAt = Instant.now(clock);
    venue.updatedAt = venue.createdAt;
    return venue;
  }

  public VenueSection addSection(
      String name, int rowCount, int seatsPerRow, PriceTier tier, Clock clock) {
    if (rowCount <= 0 || seatsPerRow <= 0) {
      throw new IllegalArgumentException(
          "Section '" + name + "' needs at least one row and one seat per row.");
    }
    if (sections.stream().anyMatch(section -> section.getName().equals(name))) {
      throw new IllegalArgumentException("Section name already used in this venue: " + name);
    }

    VenueSection section =
        new VenueSection(this, name, rowCount, seatsPerRow, tier, Instant.now(clock));
    sections.add(section);

    return section;
  }

  /** Both sides: out of the list (orphanRemoval deletes it) and the child forgets its parent. */
  public void removeSection(VenueSection section) {
    if (sections.remove(section)) {
      section.detach();
    }
  }

  /** A read-only copy: outside code cannot add a section past the checks above. */
  public List<VenueSection> getSections() {
    return List.copyOf(sections);
  }

  public int capacity() {
    return sections.stream().mapToInt(VenueSection::capacity).sum();
  }

  public UUID getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getCity() {
    return city;
  }

  public String getAddress() {
    return address;
  }

  public ZoneId getTimezone() {
    return timezone;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof Venue venue && id.equals(venue.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
