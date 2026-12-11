package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.identity.internal.application.SocialLoginService;
import com.ticketing.identity.internal.application.SocialLoginService.SocialProfile;
import com.ticketing.identity.internal.domain.Provider;
import com.ticketing.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T2 B4: the service behind social login, tested without a browser. Given what the provider said
 * about the person (SocialProfile), it finds or creates our user and issues a refresh token, all in
 * one transaction.
 */
class SocialLoginServiceIntegrationTest extends PostgresIntegrationTest {

  @Autowired SocialLoginService socialLogin;
  @Autowired JdbcTemplate jdbc;

  private static SocialProfile google(String subject, String email, boolean verified) {
    return new SocialProfile(Provider.GOOGLE, subject, email, verified, "Ana");
  }

  private UUID userIdOf(Provider provider, String subject) {
    return jdbc.queryForObject(
        "SELECT user_id FROM user_identities WHERE provider = ? AND provider_subject = ?",
        UUID.class,
        provider.name(),
        subject);
  }

  private static String sha256Hex(String raw) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void should_createUserIdentityAndRefreshToken_when_subjectIsNew() throws Exception {
    String subject = "g-" + UUID.randomUUID();
    String email = "ana-" + UUID.randomUUID() + "@example.com";

    String refreshToken =
        socialLogin.login(google(subject, email, true), "127.0.0.1", "test-agent");

    UUID userId = userIdOf(Provider.GOOGLE, subject);
    Map<String, Object> user =
        jdbc.queryForMap(
            "SELECT email::text AS email, password_hash, display_name, status FROM users WHERE id = ?",
            userId);
    assertThat(user)
        .containsEntry("email", email)
        .containsEntry("password_hash", null)
        .containsEntry("display_name", "Ana")
        .containsEntry("status", "ACTIVE");
    // the raw token is returned; only its hash is stored, and it belongs to this user
    assertThat(
            jdbc.queryForObject(
                "SELECT user_id FROM refresh_tokens WHERE token_hash = ?",
                UUID.class,
                sha256Hex(refreshToken)))
        .isEqualTo(userId);
  }

  @Test
  void should_returnSameUser_when_sameSubjectLogsInTwice() {
    String subject = "g-" + UUID.randomUUID();
    String email = "bo-" + UUID.randomUUID() + "@example.com";

    socialLogin.login(google(subject, email, true), "127.0.0.1", "test-agent");
    socialLogin.login(google(subject, email, true), "127.0.0.1", "test-agent");

    List<UUID> rows =
        jdbc.queryForList(
            "SELECT user_id FROM user_identities WHERE provider = 'GOOGLE' AND provider_subject = ?",
            UUID.class,
            subject);
    assertThat(rows).hasSize(1); // no second identity
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Long.class, rows.get(0)))
        .isEqualTo(2L); // but two logins = two refresh-token families
  }

  @Test
  void should_storeNoEmailOnUser_when_providerEmailIsNotVerified() {
    String subject = "g-" + UUID.randomUUID();
    String email = "cy-" + UUID.randomUUID() + "@example.com";

    socialLogin.login(google(subject, email, false), "127.0.0.1", "test-agent");

    UUID userId = userIdOf(Provider.GOOGLE, subject);
    // ADR-007: an unverified email is not trusted, so the user row gets NULL ...
    assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId))
        .isNull();
    // ... but the identity row remembers what the provider said, with the flag
    assertThat(
            jdbc.queryForMap(
                "SELECT email::text AS email, email_verified FROM user_identities WHERE provider_subject = ?",
                subject))
        .containsEntry("email", email)
        .containsEntry("email_verified", false);
  }
}
