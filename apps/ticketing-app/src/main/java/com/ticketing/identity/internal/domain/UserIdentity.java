package com.ticketing.identity.internal.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_identities")
public class UserIdentity {

  @Id private UUID id;
  private UUID userId;

  @Enumerated(EnumType.STRING)
  private Provider provider;

  private String providerSubject;

  @Column(columnDefinition = "citext")
  private String email;

  private boolean emailVerified;
  private Instant createdAt;

  protected UserIdentity() {}

  public static UserIdentity link(
      UUID userId,
      Provider provider,
      String providerSubject,
      String email,
      boolean emailVerified,
      Clock clock) {
    UserIdentity identity = new UserIdentity();
    identity.id = UUID.randomUUID();
    identity.userId = userId;
    identity.provider = provider;
    identity.providerSubject = providerSubject;
    identity.email = email;
    identity.emailVerified = emailVerified;
    identity.createdAt = Instant.now(clock);
    return identity;
  }

  public UUID getUserId() {
    return userId;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof UserIdentity identity && id.equals(identity.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
