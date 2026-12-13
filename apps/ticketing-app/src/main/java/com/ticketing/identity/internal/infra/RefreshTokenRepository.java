package com.ticketing.identity.internal.infra;

import com.ticketing.identity.internal.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
  /** Locks the row (SELECT ... FOR UPDATE): a second refresh of the same token waits here. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<RefreshToken> findByTokenHash(String tokenHash);

  /** One UPDATE for the whole family: revoke every token not yet revoked. */
  @Modifying
  @Query(
      """
      UPDATE RefreshToken t SET t.revokedAt = :now
      WHERE t.familyId = :familyId AND t.revokedAt IS NULL\
      """)
  int revokeFamily(UUID familyId, Instant now);

  /**
   * My active sessions: one row per family = its newest (head) token, still alive. Conditions:
   * replacedBy IS NULL = the head of its family; revokedAt IS NULL = not logged out; expiresAt >
   * now = not expired. startedAt = the FIRST token of the family (subquery, no N+1).
   */
  @Query(
      """
      SELECT new com.ticketing.identity.internal.infra.SessionRow(
          t.familyId, t.userAgent, t.ip,
          (SELECT MIN(f.createdAt) FROM RefreshToken f WHERE f.familyId = t.familyId),
          t.createdAt)
      FROM RefreshToken t
      WHERE t.userId = :userId
        AND t.replacedBy IS NULL
        AND t.revokedAt IS NULL
        AND t.expiresAt > :now
      ORDER BY t.createdAt DESC\
      """)
  List<SessionRow> findActiveSessions(UUID userId, Instant now);

  /**
   * Revoke ONE family, but only if it belongs to this user (t.userId = :userId is THE ownership
   * check, P1-T3 3c). Returns the number of rows changed: 0 = not mine or not there → 404.
   */
  @Modifying
  @Query(
      """
      UPDATE RefreshToken t SET t.revokedAt = :now
      WHERE t.familyId = :familyId
        AND t.userId = :userId
        AND t.revokedAt IS NULL\
      """)
  int revokeFamilyOfUser(UUID familyId, UUID userId, Instant now);
}
