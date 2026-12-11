package com.ticketing.identity.internal.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {

  @Id private UUID id;

  @Column(columnDefinition = "citext")
  private String email;

  private String passwordHash;
  private String displayName;

  @Enumerated(EnumType.STRING)
  private UserStatus status;

  @Version private long version;
  private Instant createdAt;

  /** For JPA only: it creates an empty object, then fills it from a row. */
  protected User() {}

  public static User register(String email, String passwordHash, String displayName, Clock clock) {
    User user = new User();
    user.id = UUID.randomUUID();
    user.email = email;
    user.passwordHash = passwordHash;
    user.displayName = displayName;
    user.status = UserStatus.ACTIVE;
    user.createdAt = Instant.now(clock);
    return user;
  }

  public static User registerSocial(String verifiedEmailOrNull, String displayName, Clock clock) {
    return register(verifiedEmailOrNull, null, displayName, clock);
  }

  public UUID getId() {
    return id;
  }

  public String getEmail() {
    return email;
  }

  public String getPasswordHash() {
    return passwordHash;
  }

  public String getDisplayName() {
    return displayName;
  }

  public UserStatus getStatus() {
    return status;
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof User user && id.equals(user.id);
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
