package com.ticketing.identity.internal.api;

import com.ticketing.identity.internal.application.UserProfileService;
import com.ticketing.identity.internal.domain.User;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
class MeController {
  private final UserProfileService userProfileService;

  MeController(UserProfileService userProfileService) {
    this.userProfileService = userProfileService;
  }

  @GetMapping("/me")
  MeResponse me(@AuthenticationPrincipal Jwt jwt) {
    User user = userProfileService.get(UUID.fromString(jwt.getSubject())); // sub = user id
    return new MeResponse(user.getId(), user.getEmail(), user.getDisplayName());
  }
}
