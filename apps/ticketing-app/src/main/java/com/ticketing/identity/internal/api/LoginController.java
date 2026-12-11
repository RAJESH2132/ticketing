package com.ticketing.identity.internal.api;

import static com.ticketing.identity.internal.api.RefreshCookies.userAgent;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.application.InvalidRefreshTokenException;
import com.ticketing.identity.internal.application.LoginService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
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

  private final LoginService loginService;
  private final SecurityProperties security;
  private final RefreshCookies refreshCookies;

  LoginController(
      LoginService loginService, SecurityProperties security, RefreshCookies refreshCookies) {
    this.loginService = loginService;
    this.security = security;
    this.refreshCookies = refreshCookies;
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
    Cookie cookie = WebUtils.getCookie(http, refreshCookies.name());
    if (cookie == null) {
      throw new InvalidRefreshTokenException();
    }
    LoginService.IssuedTokens tokens =
        loginService.refresh(cookie.getValue(), http.getRemoteAddr(), userAgent(http));
    return withRefreshCookie(tokens, response);
  }

  @PostMapping("/logout")
  ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
    Cookie cookie = WebUtils.getCookie(http, refreshCookies.name());
    if (cookie != null) {
      loginService.logout(cookie.getValue());
    }
    refreshCookies.clear(response);
    return ResponseEntity.noContent().build();
  }

  /** 200 + Set-Cookie with the new refresh token + the access token in the body. */
  private ResponseEntity<LoginResponse> withRefreshCookie(
      LoginService.IssuedTokens tokens, HttpServletResponse response) {
    refreshCookies.write(response, tokens.refreshToken());
    return ResponseEntity.ok()
        .body(
            new LoginResponse(
                tokens.accessToken(), "Bearer", security.accessTokenTtl().toSeconds()));
  }
}
