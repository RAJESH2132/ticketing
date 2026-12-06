package com.ticketing.identity.internal.api;

import com.ticketing.identity.internal.application.RegistrationService;
import com.ticketing.identity.internal.domain.User;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class RegisterController {
  private final RegistrationService registrationService;

  RegisterController(RegistrationService registrationService) {
    this.registrationService = registrationService;
  }

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  RegisterResponse register(@Valid @RequestBody RegisterRequest request) {
    User user =
        registrationService.register(request.email(), request.password(), request.displayName());
    return new RegisterResponse(user.getId(), user.getEmail(), user.getDisplayName());
  }
}
