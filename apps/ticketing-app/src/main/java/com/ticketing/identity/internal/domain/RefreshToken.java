package com.ticketing.identity.internal.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** One refresh token, stored only as its SHA-256 hash (ADR-005). */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

  @Id private UUID id;
  private UUID userId;
  private UUID familyId;
  private String tokenHash;
  private Instant expiresAt;
  private Instant revokedAt;
  private UUID replacedBy;
  private String ip;
  private String userAgent;
  private Instant createdAt;

  /** For JPA only. */
  protected RefreshToken() {}

  public static RefreshToken issue(
      UUID userId,
      UUID familyId,
      String tokenHash,
      Duration ttl,
      String ip,
      String userAgent,
      Clock clock) {
    RefreshToken token = new RefreshToken();
    token.id = UUID.randomUUID();
    token.userId = userId;
    token.familyId = familyId;
    token.tokenHash = tokenHash;
    token.createdAt = Instant.now(clock);
    token.expiresAt = token.createdAt.plus(ttl);
    token.ip = ip;
    token.userAgent = userAgent;
    return token;
  }

  /** Never used for a refresh and never revoked. */
  public boolean isUnused() {
    return revokedAt == null && replacedBy == null;
  }

  /** Expired once "now" has reached expiresAt. */
  public boolean isExpired(Clock clock) {
    return !Instant.now(clock).isBefore(expiresAt);
  }

  /** Rotation: this token is used up and points to its successor. */
  public void markReplacedBy(UUID successorId) {
    this.replacedBy = successorId;
  }

  public UUID getId() {
    return id;
  }

  public UUID getUserId() {
    return userId;
  }

  public UUID getFamilyId() {
    return familyId;
  }

  @Override
  public boolean equals(Object other) {
    return this == other || (other instanceof RefreshToken token && id.equals(token.id));
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
