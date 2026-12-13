package com.ticketing.identity.internal.application;

import com.ticketing.identity.internal.domain.Provider;
import com.ticketing.identity.internal.domain.Role;
import com.ticketing.identity.internal.domain.User;
import com.ticketing.identity.internal.domain.UserIdentity;
import com.ticketing.identity.internal.domain.UserRole;
import com.ticketing.identity.internal.domain.UserStatus;
import com.ticketing.identity.internal.infra.UserIdentityRepository;
import com.ticketing.identity.internal.infra.UserRepository;
import com.ticketing.identity.internal.infra.UserRoleRepository;
import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SocialLoginService {
  public record SocialProfile(
      Provider provider, String subject, String email, boolean emailVerified, String displayName) {}

  private final UserRepository users;
  private final UserRoleRepository userRoles;
  private final UserIdentityRepository identities;
  private final RefreshTokenService refreshTokens;
  private final Clock clock;

  public SocialLoginService(
      UserRepository users,
      UserRoleRepository userRoles,
      UserIdentityRepository identities,
      RefreshTokenService refreshTokens,
      Clock clock) {
    this.users = users;
    this.userRoles = userRoles;
    this.identities = identities;
    this.refreshTokens = refreshTokens;
    this.clock = clock;
  }

  @Transactional
  public String login(SocialProfile profile, String ip, String userAgent) {
    User user =
        identities
            .findByProviderAndProviderSubject(profile.provider(), profile.subject())
            .map(identity -> users.findById(identity.getUserId()).orElseThrow())
            .orElseGet(() -> linkOrCreateUser(profile));
    if (user.getStatus() != UserStatus.ACTIVE) {
      throw new InvalidCredentialsException(); // ADR-007 rule 5: blocked = no tokens
    }

    return refreshTokens.issueForNewLogin(user.getId(), ip, userAgent);
  }

  private User linkOrCreateUser(SocialProfile profile) {
    // Step 1: decide WHICH user this new identity belongs to
    User user;
    Optional<User> existing = existingUserWithVerifiedEmail(profile);
    if (existing.isPresent()) {
      user = existing.get();
    } else {
      String verifiedEmailOrNull = profile.emailVerified() ? profile.email() : null;
      user =
          users.save(
              User.registerSocial(
                  verifiedEmailOrNull, displayNameFrom(profile.displayName()), clock));
      userRoles.save(UserRole.grant(user.getId(), Role.USER, clock));
    }

    identities.save(
        UserIdentity.link(
            user.getId(),
            profile.provider(),
            profile.subject(),
            profile.email(),
            profile.emailVerified(),
            clock));
    return user;
  }

  /** Empty unless the provider PROVED the email AND one of our users already has it. */
  private Optional<User> existingUserWithVerifiedEmail(SocialProfile profile) {
    if (!profile.emailVerified() || profile.email() == null) {
      return Optional.empty(); // not proven or missing: NEVER link (takeover attack)
    }
    return users.findByEmailIgnoreCase(profile.email()); // look up our users by that email
  }

  private static final String FALLBACK_DISPLAY_NAME = "User";
  private static final int MAX_DISPLAY_NAME = 100; // users.display_name is varchar(100)

  /** Provider name, trimmed and cut to the column size; a fallback if missing or blank. */
  static String displayNameFrom(String name) {
    if (name == null || name.isBlank()) {
      return FALLBACK_DISPLAY_NAME;
    }
    String trimmed = name.strip(); // remove spaces at both ends
    return trimmed.length() <= MAX_DISPLAY_NAME ? trimmed : trimmed.substring(0, MAX_DISPLAY_NAME);
  }
}
