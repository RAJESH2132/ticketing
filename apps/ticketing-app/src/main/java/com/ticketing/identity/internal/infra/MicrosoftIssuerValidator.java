package com.ticketing.identity.internal.infra;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Microsoft "common" (multi-tenant): every organisation has its own issuer, so instead of one exact
 * value we check the SHAPE of iss and that its tenant id equals the tid claim (P1-T2 2c).
 */
final class MicrosoftIssuerValidator implements OAuth2TokenValidator<Jwt> {

  /** ^ start, $ end: nothing before or after. ( ) = the tenant id we want to read out. */
  private static final Pattern ISSUER =
      Pattern.compile("^https://login\\.microsoftonline\\.com/([0-9a-fA-F-]{36})/v2\\.0$");

  @Override
  public OAuth2TokenValidatorResult validate(Jwt token) {
    String issuer = token.getClaimAsString("iss");
    String tenantId = token.getClaimAsString("tid");

    Matcher match = ISSUER.matcher(issuer == null ? "" : issuer);
    if (match.matches() && match.group(1).equalsIgnoreCase(tenantId)) {
      return OAuth2TokenValidatorResult.success();
    }
    return OAuth2TokenValidatorResult.failure(
        new OAuth2Error(
            "invalid_id_token", "Microsoft issuer does not match the token's tenant (tid)", null));
  }
}
