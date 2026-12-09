package com.ticketing.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration(proxyBeanMethods = false)
class JwtKeyConfig {

  /** Minimum RSA key size considered safe for RS256. */
  private static final int RSA_KEY_BITS = 2048;

  /** Not prod: a fresh RSA key pair in memory at every start. */
  @Bean
  @Profile("!prod")
  RSAKey generatedRsaKey() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(RSA_KEY_BITS);
    KeyPair pair = generator.generateKeyPair();
    return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
        .privateKey((RSAPrivateKey) pair.getPrivate())
        .keyID(UUID.randomUUID().toString())
        .build();
  }

  /** Prod: one fixed key pair from environment variables (PEM text), same on every server. */
  @Bean
  @Profile("prod")
  RSAKey rsaKeyFromEnvironment(
      @Value("${JWT_PRIVATE_KEY}") String privateKeyPem,
      @Value("${JWT_PUBLIC_KEY}") String publicKeyPem)
      throws Exception {
    RSAPrivateKey privateKey = RsaKeyConverters.pkcs8().convert(toStream(privateKeyPem));
    RSAPublicKey publicKey = RsaKeyConverters.x509().convert(toStream(publicKeyPem));
    return new RSAKey.Builder(publicKey)
        .privateKey(privateKey)
        .keyIDFromThumbprint() // kid = a hash of the public key: the same on every server
        .build();
  }

  private static InputStream toStream(String pem) {
    return new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8));
  }

  /** Signs tokens with the PRIVATE key. */
  @Bean
  JwtEncoder jwtEncoder(RSAKey rsaKey) {
    return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey)));
  }

  /** Verifies tokens with the PUBLIC key, then checks exp, iss and aud. */
  @Bean
  JwtDecoder jwtDecoder(RSAKey rsaKey, SecurityProperties security) throws Exception {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build();
    OAuth2TokenValidator<Jwt> audience =
        new JwtClaimValidator<List<String>>(
            "aud", aud -> aud != null && aud.contains(security.audience()));
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(security.issuer()), audience));
    return decoder;
  }
}
