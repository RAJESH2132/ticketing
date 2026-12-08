package com.ticketing.identity.internal.api;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.application.InvalidRefreshTokenException;
import com.ticketing.identity.internal.application.LoginService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

/** Login and refresh: access token in the JSON body, refresh token in an HttpOnly cookie. */
@RestController
@RequestMapping("/api/v1/auth")
class LoginController {
  private static final String COOKIE_PATH = "/api/v1/auth";
  private static final int MAX_USER_AGENT = 255; // column is varchar(255)

  private final LoginService loginService;
  private final SecurityProperties security;

  LoginController(LoginService loginService, SecurityProperties security) {
    this.loginService = loginService;
    this.security = security;
  }

  @PostMapping("/login")
  ResponseEntity<LoginResponse> login(
      @Valid @RequestBody LoginRequest request, HttpServletRequest http) {
    LoginService.IssuedTokens tokens =
        loginService.login(
            request.email(), request.password(), http.getRemoteAddr(), userAgent(http));
    return withRefreshCookie(tokens);
  }

  @PostMapping("/refresh")
  ResponseEntity<LoginResponse> refresh(HttpServletRequest http) {
    Cookie cookie = WebUtils.getCookie(http, security.refreshCookie().name());
    if (cookie == null) {
      throw new InvalidRefreshTokenException();
    }
    LoginService.IssuedTokens tokens =
        loginService.refresh(cookie.getValue(), http.getRemoteAddr(), userAgent(http));
    return withRefreshCookie(tokens);
  }

  /** 200 + Set-Cookie with the new refresh token + the access token in the body. */
  private ResponseEntity<LoginResponse> withRefreshCookie(LoginService.IssuedTokens tokens) {
    SecurityProperties.RefreshCookie settings = security.refreshCookie();
    ResponseCookie cookie =
        ResponseCookie.from(settings.name(), tokens.refreshToken())
            .httpOnly(true) // JavaScript can't read it (XSS can't steal it)
            .secure(settings.secure()) // HTTPS only outside local
            .sameSite(settings.sameSite()) // not sent on cross-site requests
            .path(COOKIE_PATH) // sent only to the auth endpoints
            .maxAge(security.refreshTokenTtl()) // lives as long as the refresh token
            .build();
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, cookie.toString())
        .body(
            new LoginResponse(
                tokens.accessToken(), "Bearer", security.accessTokenTtl().toSeconds()));
  }

  /** Browsers can send user agents longer than the column; cut instead of failing with 500. */
  private static String userAgent(HttpServletRequest http) {
    String ua = http.getHeader("User-Agent");
    return ua == null || ua.length() <= MAX_USER_AGENT ? ua : ua.substring(0, MAX_USER_AGENT);
  }
}
