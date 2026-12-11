package com.ticketing.identity.internal.api;

import com.ticketing.config.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

/**
 * Every failed social login ends here (bad state, replayed code, cancel at the provider, blocked
 * user): throw the login session away (ADR-006) and send the browser to the SPA error page.
 */
@Component
class SocialLoginFailureHandler implements AuthenticationFailureHandler {

  private final SecurityProperties security;

  SocialLoginFailureHandler(SecurityProperties security) {
    this.security = security;
  }

  /** Spring calls this when one of ITS checks fails. */
  @Override
  public void onAuthenticationFailure(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
      throws IOException {
    fail(request, response);
  }

  /** Also called by the success handler when OUR check (blocked user) fails. */
  void fail(HttpServletRequest request, HttpServletResponse response) throws IOException {
    HttpSession session = request.getSession(false);
    if (session != null) {
      session.invalidate();
    }
    response.sendRedirect(security.socialLogin().failureRedirect());
  }
}
