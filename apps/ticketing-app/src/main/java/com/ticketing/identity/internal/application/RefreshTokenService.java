package com.ticketing.identity.internal.application;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.domain.RefreshToken;
import com.ticketing.identity.internal.infra.RefreshTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues and rotates refresh tokens (ADR-005). Only SHA-256 hashes are stored. */
@Service
public class RefreshTokenService {
  private static final int TOKEN_BYTES = 32; // 256 bits

  private final RefreshTokenRepository tokens;
  private final SecurityProperties security;
  private final Clock clock;
  private final SecureRandom random = new SecureRandom();

  public RefreshTokenService(
      RefreshTokenRepository tokens, SecurityProperties security, Clock clock) {
    this.tokens = tokens;
    this.security = security;
    this.clock = clock;
  }

  /** The result of a successful rotation: who it is, and the new RAW token for the cookie. */
  public record Rotation(UUID userId, String refreshToken) {}

  /** Login: starts a NEW family. Returns the raw token; only its hash is stored. */
  @Transactional
  public String issueForNewLogin(UUID userId, String ip, String userAgent) {
    String raw = newRawToken();
    tokens.save(
        RefreshToken.issue(
            userId,
            UUID.randomUUID(),
            sha256Hex(raw),
            security.refreshTokenTtl(),
            ip,
            userAgent,
            clock));
    return raw;
  }

  /** Refresh: use up the old token, issue its successor in the SAME family. */
  @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
  public Rotation rotate(String rawToken, String ip, String userAgent) {
    RefreshToken current =
        tokens
            .findByTokenHash(sha256Hex(rawToken)) // row gets locked (SELECT ... FOR UPDATE)
            .orElseThrow(InvalidRefreshTokenException::new);

    if (!current.isUnused()) { // already used or revoked → reuse
      tokens.revokeFamily(current.getFamilyId(), Instant.now(clock)); // kill the family
      throw new InvalidRefreshTokenException();
    }
    if (current.isExpired(clock)) {
      throw new InvalidRefreshTokenException();
    }

    String newRaw = newRawToken();
    RefreshToken next =
        RefreshToken.issue(
            current.getUserId(),
            current.getFamilyId(),
            sha256Hex(newRaw),
            security.refreshTokenTtl(),
            ip,
            userAgent,
            clock);
    tokens.save(next);
    current.markReplacedBy(next.getId()); // no save() needed: dirty checking (Q4)
    return new Rotation(current.getUserId(), newRaw);
  }

  @Transactional
  public void revokeFamilyOf(String rawToken) {
    tokens
        .findByTokenHash(sha256Hex(rawToken))
        .ifPresent(token -> tokens.revokeFamily(token.getFamilyId(), Instant.now(clock)));
  }

  private String newRawToken() {
    byte[] bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String sha256Hex(String value) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is always available in Java", e);
    }
  }
}
