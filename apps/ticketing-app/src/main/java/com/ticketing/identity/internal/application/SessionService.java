package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.infra.RefreshTokenRepository;
import com.ticketing.identity.internal.infra.SessionRow;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** "My sessions" (P1-T3 3c): one session = one refresh-token family = one login on one device. */
@Service
public class SessionService {
  private final RefreshTokenRepository tokens;
  private final Clock clock;

  public SessionService(RefreshTokenRepository tokens, Clock clock) {
    this.tokens = tokens;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public List<SessionRow> list(UUID userId) {
    return tokens.findActiveSessions(userId, Instant.now(clock));
  }

  @Transactional
  public void revoke(UUID userId, UUID sessionId) {
    int changed = tokens.revokeFamilyOfUser(sessionId, userId, Instant.now(clock));
    if (changed == 0) {
      throw new SessionNotFoundException(); // not mine OR doesn't exist: same path, same 404
    }
  }
}
