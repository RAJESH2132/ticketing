package com.ticketing.identity.internal.api;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.application.InvalidRefreshTokenException;
import com.ticketing.identity.internal.application.LoginService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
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
      @Valid @RequestBody LoginRequest request,
      HttpServletRequest http,
      CsrfToken csrfToken,
      HttpServletResponse response) {
    csrfToken.getToken(); // loads the lazy token → Spring writes the XSRF-TOKEN cookie
    LoginService.IssuedTokens tokens =
        loginService.login(
            request.email(), request.password(), http.getRemoteAddr(), userAgent(http));
    return withRefreshCookie(tokens, response);
  }

  @PostMapping("/refresh")
  ResponseEntity<LoginResponse> refresh(HttpServletRequest http, HttpServletResponse response) {
    Cookie cookie = WebUtils.getCookie(http, security.refreshCookie().name());
    if (cookie == null) {
      throw new InvalidRefreshTokenException();
    }
    LoginService.IssuedTokens tokens =
        loginService.refresh(cookie.getValue(), http.getRemoteAddr(), userAgent(http));
    return withRefreshCookie(tokens, response);
  }

  @PostMapping("/logout")
  ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
    Cookie cookie = WebUtils.getCookie(http, security.refreshCookie().name());
    if (cookie != null) {
      loginService.logout(cookie.getValue());
    }
    response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString());
    return ResponseEntity.noContent().build();
  }

  /** 200 + Set-Cookie with the new refresh token + the access token in the body. */
  private ResponseEntity<LoginResponse> withRefreshCookie(
      LoginService.IssuedTokens tokens, HttpServletResponse response) {
    ResponseCookie cookie = refreshCookie(tokens.refreshToken(), security.refreshTokenTtl());
    response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString()); // ADD, never replace
    return ResponseEntity.ok()
        .body(
            new LoginResponse(
                tokens.accessToken(), "Bearer", security.accessTokenTtl().toSeconds()));
  }

  /**
   * Same name, path and flags every time: the browser only replaces/deletes a cookie that matches.
   */
  private ResponseCookie refreshCookie(String value, Duration maxAge) {
    SecurityProperties.RefreshCookie settings = security.refreshCookie();
    return ResponseCookie.from(settings.name(), value)
        .httpOnly(true)
        .secure(settings.secure())
        .sameSite(settings.sameSite())
        .path(COOKIE_PATH)
        .maxAge(maxAge)
        .build();
  }

  /** Browsers can send user agents longer than the column; cut instead of failing with 500. */
  private static String userAgent(HttpServletRequest http) {
    String ua = http.getHeader("User-Agent");
    return ua == null || ua.length() <= MAX_USER_AGENT ? ua : ua.substring(0, MAX_USER_AGENT);
  }
}
