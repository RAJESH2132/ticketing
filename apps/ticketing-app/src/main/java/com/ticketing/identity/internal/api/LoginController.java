package com.ticketing.identity.internal.api;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.application.LoginService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class LoginController {
  private final LoginService loginService;
  private final SecurityProperties security;

  LoginController(LoginService loginService, SecurityProperties security) {
    this.loginService = loginService;
    this.security = security;
  }

  @PostMapping("/login")
  LoginResponse login(@Valid @RequestBody LoginRequest request) {
    String token = loginService.login(request.email(), request.password());
    return new LoginResponse(token, "Bearer", security.accessTokenTtl().toSeconds());
  }
}
