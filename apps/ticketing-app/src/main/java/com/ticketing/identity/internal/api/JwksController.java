package com.ticketing.identity.internal.api;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Publishes our PUBLIC key so other services can verify our tokens (never the private key). */
@RestController
class JwksController {
  private final RSAKey rsaKey;

  JwksController(RSAKey rsaKey) {
    this.rsaKey = rsaKey;
  }

  @GetMapping("/.well-known/jwks.json")
  Map<String, Object> jwks() {
    return new JWKSet(rsaKey.toPublicJWK()).toJSONObject();
  }
}
