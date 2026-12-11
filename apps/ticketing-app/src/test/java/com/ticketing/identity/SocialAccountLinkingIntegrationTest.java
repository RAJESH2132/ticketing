package com.ticketing.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.identity.internal.application.SocialLoginService;
import com.ticketing.identity.internal.application.SocialLoginService.SocialProfile;
import com.ticketing.identity.internal.domain.Provider;
import com.ticketing.support.PostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * P1-T2 part 2b: the linking rules of ADR-007 for an UNKNOWN (provider, subject).
 *
 * <pre>
 * provider says        existing user with that email?   result
 * verified email       yes                              LINK to that user
 * verified email       no                               new user with the email   (B4 test)
 * unverified email     yes                              new user, email NULL (takeover blocked)
 * unverified email     no                               new user, email NULL      (B4 test)
 * no email             -                                new user, email NULL
 * </pre>
 *
 * Plus the display name: the provider's name, else a fallback; never longer than the column.
 */
class SocialAccountLinkingIntegrationTest extends PostgresIntegrationTest {

  private static final String PASSWORD_HASH = "$2a$12$existing.local.user.hash.for.linking.tests";

  @Autowired SocialLoginService socialLogin;
  @Autowired JdbcTemplate jdbc;

  /** A user who registered with email + password (P1-T1), inserted directly. */
  private UUID existingLocalUser(String email) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, status, version, created_at)"
            + " VALUES (?, ?, ?, 'Local Lee', 'ACTIVE', 0, now())",
        id,
        email,
        PASSWORD_HASH);
    return id;
  }

  private UUID login(
      Provider provider, String subject, String email, boolean verified, String name) {
    socialLogin.login(
        new SocialProfile(provider, subject, email, verified, name), "127.0.0.1", "test-agent");
    return jdbc.queryForObject(
        "SELECT user_id FROM user_identities WHERE provider = ? AND provider_subject = ?",
        UUID.class,
        provider.name(),
        subject);
  }

  private Map<String, Object> userRow(UUID id) {
    return jdbc.queryForMap(
        "SELECT email::text AS email, password_hash, display_name FROM users WHERE id = ?", id);
  }

  private static String uniqueEmail(String prefix) {
    return prefix + "-" + UUID.randomUUID() + "@example.com";
  }

  // ---------------------------------------------------------------- linking

  @Test
  void should_linkToExistingUser_when_verifiedEmailMatches() {
    String email = uniqueEmail("lee");
    UUID local = existingLocalUser(email);

    // provider sends the same address in different letter case: still the same person
    UUID linked =
        login(Provider.GOOGLE, "g-" + UUID.randomUUID(), email.toUpperCase(), true, "Lee");

    assertThat(linked).isEqualTo(local); // identity attached to the EXISTING user
    assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Long.class, email))
        .isEqualTo(1L); // no second account
    assertThat(userRow(local))
        .containsEntry("password_hash", PASSWORD_HASH) // password login still works
        .containsEntry("display_name", "Local Lee"); // provider does not overwrite our data
  }

  @Test
  void should_linkGoogleAndMicrosoftToSameUser_when_bothSendSameVerifiedEmail() {
    String email = uniqueEmail("mo");

    UUID viaGoogle = login(Provider.GOOGLE, "g-" + UUID.randomUUID(), email, true, "Mo");
    UUID viaMicrosoft = login(Provider.MICROSOFT, "m-" + UUID.randomUUID(), email, true, "Mo");

    assertThat(viaMicrosoft).isEqualTo(viaGoogle);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM user_identities WHERE user_id = ?", Long.class, viaGoogle))
        .isEqualTo(2L); // one user, two identities
  }

  @Test
  void should_createSeparateUserWithoutEmail_when_unverifiedEmailMatchesExistingUser() {
    // THE account-takeover attempt: attacker's provider account claims the victim's address
    String victimEmail = uniqueEmail("victim");
    UUID victim = existingLocalUser(victimEmail);

    UUID attacker = login(Provider.MICROSOFT, "m-" + UUID.randomUUID(), victimEmail, false, "Eve");

    assertThat(attacker).isNotEqualTo(victim);
    assertThat(userRow(attacker).get("email")).isNull(); // victim's address not "taken" twice
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM user_identities WHERE user_id = ?", Long.class, victim))
        .isZero(); // victim's account untouched
  }

  @Test
  void should_createUserWithoutEmail_when_providerSendsNoEmail() {
    String subject = "m-" + UUID.randomUUID();

    UUID user = login(Provider.MICROSOFT, subject, null, false, "No Mail");

    assertThat(userRow(user).get("email")).isNull();
    assertThat(
            jdbc.queryForMap(
                "SELECT email::text AS email, email_verified FROM user_identities"
                    + " WHERE provider_subject = ?",
                subject))
        .containsEntry("email", null)
        .containsEntry("email_verified", false);
  }

  // ---------------------------------------------------------------- display name

  @Test
  void should_useFallbackDisplayName_when_providerSendsNoName() {
    UUID missing = login(Provider.GOOGLE, "g-" + UUID.randomUUID(), uniqueEmail("a"), true, null);
    UUID blank = login(Provider.GOOGLE, "g-" + UUID.randomUUID(), uniqueEmail("b"), true, "   ");

    assertThat(userRow(missing)).containsEntry("display_name", "User");
    assertThat(userRow(blank)).containsEntry("display_name", "User");
  }

  @Test
  void should_trimAndCutDisplayName_when_providerNameIsTooLong() {
    String longName = "  " + "x".repeat(150) + "  "; // column is varchar(100)

    UUID user = login(Provider.GOOGLE, "g-" + UUID.randomUUID(), uniqueEmail("c"), true, longName);

    assertThat(userRow(user)).containsEntry("display_name", "x".repeat(100));
  }
}
