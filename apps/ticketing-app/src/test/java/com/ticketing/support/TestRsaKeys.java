package com.ticketing.support;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * A throwaway RSA key pair as PEM text, the format prod reads from JWT_PRIVATE_KEY and
 * JWT_PUBLIC_KEY. Generated in memory per test run: no key file is ever committed.
 */
public final class TestRsaKeys {

  private static final KeyPair PAIR = generate();

  /** Private key in PKCS#8 PEM format (what RsaKeyConverters.pkcs8() reads). */
  public static final String PRIVATE_PEM = pem("PRIVATE KEY", PAIR.getPrivate().getEncoded());

  /** Public key in X.509 PEM format (what RsaKeyConverters.x509() reads). */
  public static final String PUBLIC_PEM = pem("PUBLIC KEY", PAIR.getPublic().getEncoded());

  private TestRsaKeys() {}

  private static KeyPair generate() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String pem(String type, byte[] der) {
    Base64.Encoder base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII));
    return "-----BEGIN "
        + type
        + "-----\n"
        + base64.encodeToString(der)
        + "\n-----END "
        + type
        + "-----\n";
  }
}
