package com.ticketing.catalog.internal.api;

import com.ticketing.catalog.internal.application.Caller;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/** Who is calling: user id from the signed token's sub, admin from its ROLE_ADMIN authority. */
final class Callers {
  private Callers() {}

  static Caller of(Authentication authentication) {
    Jwt jwt = (Jwt) authentication.getPrincipal();
    boolean admin =
        authentication.getAuthorities().stream()
            .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    return new Caller(UUID.fromString(jwt.getSubject()), admin);
  }

  /** For public endpoints: the caller if a valid token was sent, null for anonymous. */
  static Caller ofNullable(Authentication authentication) {
    return authentication == null ? null : of(authentication);
  }
}
