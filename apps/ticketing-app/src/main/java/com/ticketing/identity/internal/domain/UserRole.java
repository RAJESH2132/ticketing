package com.ticketing.identity.internal.domain;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_roles")
public class UserRole {

  @Embeddable
  public record Id(UUID userId, @Enumerated(EnumType.STRING) Role role) implements Serializable {}

  @EmbeddedId private Id id;
  private Instant createdAt;

  protected UserRole() {}

  public static UserRole grant(UUID userId, Role role, Clock clock) {
    UserRole userRole = new UserRole();
    userRole.id = new Id(userId, role);
    userRole.createdAt = Instant.now(clock);
    return userRole;
  }

  public Role getRole() {
    return id.role();
  }
}
