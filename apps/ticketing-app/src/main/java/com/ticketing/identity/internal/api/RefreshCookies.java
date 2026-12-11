package com.ticketing.identity.internal.api;

import com.ticketing.config.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The one place that writes the refresh-token cookie, for password login AND social login (P1-T2).
 * Same name, path and flags every time: the browser only replaces/deletes a cookie that matches.
 */
@Component
class RefreshCookies {
  static final String COOKIE_PATH = "/api/v1/auth";
  private static final int MAX_USER_AGENT = 255; // column is varchar(255)

  private final SecurityProperties security;

  RefreshCookies(SecurityProperties security) {
    this.security = security;
  }

  /** Adds Set-Cookie with a fresh refresh token. ADD, never replace (other cookies may be set). */
  void write(HttpServletResponse response, String rawRefreshToken) {
    response.addHeader(
        HttpHeaders.SET_COOKIE, cookie(rawRefreshToken, security.refreshTokenTtl()).toString());
  }

  /** Adds Set-Cookie that deletes the refresh cookie (empty value, Max-Age=0). */
  void clear(HttpServletResponse response) {
    response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
  }

  String name() {
    return security.refreshCookie().name();
  }

  private ResponseCookie cookie(String value, Duration maxAge) {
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
  static String userAgent(HttpServletRequest http) {
    String ua = http.getHeader("User-Agent");
    return ua == null || ua.length() <= MAX_USER_AGENT ? ua : ua.substring(0, MAX_USER_AGENT);
  }
}
