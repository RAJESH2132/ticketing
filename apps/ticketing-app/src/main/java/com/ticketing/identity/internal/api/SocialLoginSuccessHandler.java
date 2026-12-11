package com.ticketing.identity.internal.api;

import static com.ticketing.identity.internal.api.RefreshCookies.userAgent;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.application.InvalidCredentialsException;
import com.ticketing.identity.internal.application.SocialLoginService;
import com.ticketing.identity.internal.application.SocialLoginService.SocialProfile;
import com.ticketing.identity.internal.domain.Provider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Locale;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * Runs AFTER Spring verified the ID token (state, code swap, PKCE, signature, nonce). Turns the
 * provider's person into OUR user + refresh cookie, then sends the browser to the SPA.
 */
@Component
class SocialLoginSuccessHandler implements AuthenticationSuccessHandler {

  private final SocialLoginService socialLogin;
  private final RefreshCookies refreshCookies;
  private final SecurityProperties security;
  private final SocialLoginFailureHandler failureHandler;

  SocialLoginSuccessHandler(
      SocialLoginService socialLogin,
      RefreshCookies refreshCookies,
      SecurityProperties security,
      SocialLoginFailureHandler failureHandler) {
    this.socialLogin = socialLogin;
    this.refreshCookies = refreshCookies;
    this.security = security;
    this.failureHandler = failureHandler;
  }

  @Override
  public void onAuthenticationSuccess(
      HttpServletRequest request, HttpServletResponse response, Authentication authentication)
      throws IOException {

    // 1. What Spring verified
    OAuth2AuthenticationToken token = (OAuth2AuthenticationToken) authentication;
    OidcUser person = (OidcUser) token.getPrincipal();
    Provider provider =
        Provider.valueOf(token.getAuthorizedClientRegistrationId().toUpperCase(Locale.ROOT));

    // 2. Translate into our own record (the service never sees Spring classes)
    SocialProfile profile =
        new SocialProfile(
            provider,
            person.getSubject(),
            person.getEmail(),
            Boolean.TRUE.equals(person.getEmailVerified()),
            person.getFullName());

    // 3. Our user + our refresh token, in the rt cookie (same cookie as password login)
    String rawRefreshToken;
    try {
      rawRefreshToken = socialLogin.login(profile, request.getRemoteAddr(), userAgent(request));
    } catch (InvalidCredentialsException blocked) {
      failureHandler.fail(request, response); // same clean ending as every other failure
      return; // stop: no cookie, no success redirect
    }
    refreshCookies.write(response, rawRefreshToken); // unchanged from here on

    // 4. The short login session has done its job (ADR-006): throw it away
    HttpSession session = request.getSession(false); // false = never create one just to delete it
    if (session != null) {
      session.invalidate();
    }

    // 5. Back to the SPA, with NO token in the URL (Q1: URLs leak)
    response.sendRedirect(security.socialLogin().successRedirect());
  }
}
