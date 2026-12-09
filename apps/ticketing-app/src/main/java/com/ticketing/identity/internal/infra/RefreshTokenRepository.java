package com.ticketing.identity.internal.infra;

import com.ticketing.identity.internal.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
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
}
