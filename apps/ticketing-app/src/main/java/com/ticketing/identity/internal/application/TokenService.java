package com.ticketing.identity.internal.application;

import com.ticketing.config.SecurityProperties;
import com.ticketing.identity.internal.domain.User;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Builds and signs access tokens (RS256) for a logged-in user. */
@Service
public class TokenService {
  private final JwtEncoder jwtEncoder;
  private final SecurityProperties security;
  private final Clock clock;

  public TokenService(JwtEncoder jwtEncoder, SecurityProperties security, Clock clock) {
    this.jwtEncoder = jwtEncoder;
    this.security = security;
    this.clock = clock;
  }

  public String issueAccessToken(User user) {
    Instant now = Instant.now(clock);
    JwtClaimsSet claims =
        JwtClaimsSet.builder()
            .issuer(security.issuer())
            .audience(List.of(security.audience()))
            .subject(user.getId().toString()) // who this token is about
            .issuedAt(now)
            .expiresAt(now.plus(security.accessTokenTtl()))
            .id(UUID.randomUUID().toString()) // jti: unique token id
            .claim("roles", List.of("USER"))
            .build();
    JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
    return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }
}
