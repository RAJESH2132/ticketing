package com.ticketing.identity.internal.api;

import com.ticketing.identity.internal.application.SessionService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** GET and DELETE /api/v1/users/me/sessions (P1-T3 3c). "me" = the token's sub, never the URL. */
@RestController
@RequestMapping("/api/v1/users/me/sessions")
class MySessionsController {
  private final SessionService sessionService;

  MySessionsController(SessionService sessionService) {
    this.sessionService = sessionService;
  }

  @GetMapping
  SessionsResponse list(@AuthenticationPrincipal Jwt jwt) {
    UUID me = UUID.fromString(jwt.getSubject()); // who is calling: from the SIGNED token
    return new SessionsResponse(
        sessionService.list(me).stream()
            .map(row ->
                new SessionResponse(
                    row.id(), row.userAgent(), row.ip(), row.startedAt(), row.lastUsedAt()))
            .toList());
  }

  @DeleteMapping("/{sessionId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID sessionId) {
    sessionService.revoke(UUID.fromString(jwt.getSubject()), sessionId);
  }
}
