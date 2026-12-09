# Authentication with JWT Access Tokens

## 1. What and Why

- After login, the client gets a short-lived (15 minutes) **access token**: a JWT signed with
  RS256 and sent on every request as `Authorization: Bearer <token>`. The server checks the
  signature and the claims (`iss`, `aud`, `exp`) without a database lookup, so APIs stay
  stateless and fast.
- The JWT payload is only encoded, never encrypted: anyone can read it, nobody can change it
  without breaking the signature. No secrets in tokens; claims are `sub`, `roles`, `iss`, `aud`,
  `exp`, `jti`.
- RS256 signs with a private key and verifies with a public key, published at
  `/.well-known/jwks.json` with a `kid`; services that only verify can never forge tokens, and
  keys can be rotated.
- Spring Security's filter chain authenticates every request before any controller runs: public
  paths are listed explicitly, everything else needs a valid token, otherwise 401.
- Login never reveals whether an email exists: the same 401 body and about the same response
  time for an unknown email and a wrong password.
- Prevents: forged identities (`alg: none`, tampered payloads, tokens for other services) and a
  database round trip on every request.

## 2. Minimal How

Files (under `apps/ticketing-app/src/main/java/com/ticketing/`):

| File | Role |
| --- | --- |
| `config/JwtKeyConfig` | RSA key (random per start locally; `JWT_PRIVATE_KEY`/`JWT_PUBLIC_KEY` PEMs in prod, `kid` from thumbprint); `JwtEncoder`; `JwtDecoder` = RS256 public key + issuer + audience validators |
| `config/SecurityConfig` | stateless chain, `permitAll` list, `anyRequest().authenticated()`, `oauth2ResourceServer.jwt` |
| `config/SecurityProperties` | `issuer`, `audience`, `access-token-ttl: 15m` |
| `identity/internal/application/TokenService` | builds claims (`sub`, `iss`, `aud`, `iat`, `exp`, `jti`, `roles`) from an injected `Clock`, signs RS256 |
| `identity/internal/api/MeController` | `@AuthenticationPrincipal Jwt` → `sub` → own profile (no id in the URL: no IDOR) |
| `identity/internal/api/JwksController` | `new JWKSet(rsaKey.toPublicJWK())`: public parts only |

The decoder, where all the checks live:
```java
NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(rsaKey.toRSAPublicKey()).build(); // RS256 only
decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
    JwtValidators.createDefaultWithIssuer(security.issuer()),                 // exp/nbf + iss
    new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(security.audience()))));
```

## 3. How It Breaks

| # | Failure | What you'd see |
| --- | --- | --- |
| 1 | Decoder accepts `alg: none` or HS256 with the public key as secret | anyone can mint tokens |
| 2 | No audience check | a token issued for another service works here |
| 3 | No issuer check | tokens from another (or a test) issuer are accepted |
| 4 | Expiry not checked, or clock skew allowance too large | stolen tokens live forever |
| 5 | Private key in the repo / in the JWKS | anyone can sign; gitleaks blocks the first, the JWKS test the second |
| 6 | Same-name import (`SecurityProperties`, `RSAKey`) | compile errors or the wrong settings (hit 5 times in 1b-1d) |
| 7 | Prod with a generated key | every restart invalidates all tokens; instances disagree |
| 8 | Logout expected to kill the access token | it keeps working up to 15 minutes (stateless by design) |

## 4. How To Handle

| # | Guard | Proved by (`identity/...IntegrationTest`) |
| --- | --- | --- |
| 1 | `withPublicKey(...)` accepts RS256 only | `ForgedAccessToken.should_return401_when_algIsNone`, `..._when_signedWithAnotherKey` |
| 2 | `JwtClaimValidator` on `aud` | `ForgedAccessToken.should_return401_when_audienceIsAnotherService` |
| 3 | `createDefaultWithIssuer` | `ForgedAccessToken.should_return401_when_issuerIsUnknown` |
| 4 | default validators (60 s skew) | `ForgedAccessToken.should_return401_when_tokenIsExpired` |
| 5 | keys from env in prod; `toPublicJWK()` | `ProdProfileTest`; `Login.should_publishOnlyThePublicKey_...` |
| 6 | review imports: pick `com.ticketing...` / `com.nimbusds...` | compile + review |
| 7 | `@Profile("prod")` key from env; `RequiredProdSecrets` fails fast by name | `ProdProfileTest` |
| 8 | short TTL; instant revocation = `jti` deny-list in Redis (not built) | notes Q25 |

Every forgery test changes ONE thing versus a valid token, and a control test
(`should_return200_when_tokenIsValid`) proves the token builder itself is right.

## 5. How To Check

```bash
curl -s localhost:8080/.well-known/jwks.json             # kty, kid, n, e; never d, p, q
# decode a token's header and payload (readable by anyone):
echo "<token>" | cut -d. -f2 | tr '_-' '/+' | base64 -d 2>/dev/null
```

### 5a. Evidence

- 1b (2026-12-07): `LoginIntegrationTest` 8/8: claims, identical 401s, timing, `/users/me`,
  tampered payload → 401, JWKS public only and `kid` matches. `./mvnw verify`: 48 tests, BUILD SUCCESS.
- 1d (2026-12-09): `ForgedAccessTokenIntegrationTest` 6/6 green on the first run: the 1b decoder
  already rejected every forgery (tests written after the code, so they guard against regressions).
  `./mvnw verify`: `Tests run: 76, Failures: 0`, `0 Checkstyle violations`, BUILD SUCCESS.

### 5b. Break-it drills

1. **Forge tokens in each way** (2026-12-09, `ForgedAccessTokenIntegrationTest`): valid control →
   200; expired 30 min ago, `{"alg":"none"}` with `roles: ["ADMIN"]` and an empty signature,
   `aud: billing-api`, `iss: https://evil.example`, signed with an attacker's own 2048-bit RSA key
   → all 401. Prediction matched: Spring returns 401 before any controller runs.
2. **Tampered payload** (2026-12-07): `USER` → `ADMIN` in the payload, signature kept → 401.

## 6. Trade-offs

| Option | Cost |
| --- | --- |
| **Chosen:** RS256 JWT, 15 min, no server state | can't revoke before expiry; claims (roles) are stale up to 15 min |
| HS256 (shared secret) | simpler, but every verifier can also forge; no JWKS |
| Opaque tokens + introspection / sessions | instant revocation, but a lookup per request; sticky or shared session store |
| Longer TTL (hours) | fewer refreshes, longer damage window for a stolen token |
| `jti` deny-list in Redis | instant logout, but every request pays a Redis lookup (stateful again) |

## 7. Interview Line

**30 seconds:** After login the client gets a 15-minute JWT signed with our private RSA key. Every
request carries it as a Bearer token, and Spring Security checks the signature with the public key
plus the issuer, audience and expiry, without touching the database. Anyone can read a JWT but
nobody can change it, so we put no secrets in it. Other services verify with our public key from
the JWKS endpoint and can never mint tokens.

**3 minutes:**
1. **Mechanism:** RS256, claims `sub`, `roles`, `iss`, `aud`, `exp`, `jti`; the decoder accepts only
   RS256 and validates `iss`, `aud`, `exp`; JWKS publishes the public key with a `kid` for rotation.
2. **Attacks tested:** `alg: none`, wrong key, wrong audience, wrong issuer, expired, tampered:
   each changes one thing versus a valid control token, each → 401.
3. **A failure I saw:** same-name imports (Boot's `SecurityProperties`, `java.security...RSAKey`)
   compiled into the wrong thing; and a prod startup without key env vars, now caught at startup.
4. **Trade-off:** stateless means no instant revocation; we keep the access token short and put
   the long-lived, revocable part in the refresh token (see the refresh-rotation card).
5. **At scale:** keys from a secret manager, rotation with two `kid`s in the JWKS during overlap,
   verifiers cache the JWKS, and a Redis `jti` deny-list only if instant logout is required.
