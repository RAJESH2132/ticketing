# Authentication flow map (P1-T1)

Which file does what, in which order, and which other files it uses.
**Kept up to date after every part of P1-T1** (see the changelog at the bottom).

Paths are shortened: `app/` = `apps/ticketing-app/src/main/java/com/ticketing/`,
`identity/` = `app/identity/internal/`.

---

## 0. The map: where every file lives

```
app/
├── config/                          ← app-wide setup (beans, filters, settings)
│   ├── SecurityConfig.java          the security rules: who may call what, CSRF (1d)
│   ├── OriginCheckFilter.java       cookie endpoints: Origin must be our frontend (1d)
│   ├── JwtKeyConfig.java            the RSA key + JwtEncoder (sign) + JwtDecoder (verify)
│   ├── SecurityProperties.java      settings: issuer, audience, token lifetimes, refresh cookie
│   ├── RequiredProdSecrets.java     prod: refuse to start if a secret is missing
│   ├── RequestIdFilter.java         gives every request an X-Request-Id
│   └── ClockConfig.java             the UTC Clock bean ("what time is it")
│
├── web/                             ← shared error handling
│   ├── ApiException.java            base class: HTTP status + error code
│   └── GlobalExceptionHandler.java  turns exceptions into JSON error responses
│
└── identity/internal/               ← the identity module
    ├── api/          HTTP in/out    controllers + request/response records
    ├── application/  the logic      services + exceptions + PasswordConfig
    ├── domain/       the data       User, UserStatus, RefreshToken (1c)
    └── infra/        the database   UserRepository, RefreshTokenRepository (1c)

resources/
├── application.yml                  ticketing.security.* settings (+ refresh-token-ttl, refresh-cookie)
├── application-prod.yml             prod reads DB_* from env; refresh cookie secure: true
├── db/migration/V2__users.sql       creates the users table
└── db/migration/V3__refresh_tokens.sql   creates refresh_tokens (1c)
```

**The layer rule** (each layer only calls the one below it):
```
 api  ──calls──▶  application  ──calls──▶  infra  ──talks to──▶  Postgres
(HTTP)            (logic)                  (repository)
                      │
                      └──uses──▶ domain (User)
```

---

## 1. App startup: what Spring builds, and from what

Before any request, Spring creates the **beans** (shared objects). An arrow means "is built from".

```
application.yml (ticketing.security.*)
        │
        ▼
SecurityProperties ─────────────────────────────┐
                                                │
ClockConfig ──▶ Clock ─────────────┐            │
                                   │            │
JwtKeyConfig                       │            │
  ├─ generatedRsaKey()   (local/test/it: new random key every start)
  │  or rsaKeyFromEnvironment()  (prod: JWT_PRIVATE_KEY + JWT_PUBLIC_KEY)
  │        │
  │        ▼
  │      RSAKey (private + public + kid)
  │        ├──▶ jwtEncoder()  = JwtEncoder  (signs with PRIVATE key)
  │        └──▶ jwtDecoder()  = JwtDecoder  (verifies with PUBLIC key) ◀── SecurityProperties
  │
PasswordConfig ──▶ PasswordEncoder (bcrypt, cost 12)
                                   │            │
                                   ▼            ▼
                         TokenService (JwtEncoder, SecurityProperties, Clock)
                         RefreshTokenService (RefreshTokenRepository, SecurityProperties, Clock)
                                        └─ creates its own SecureRandom (not a bean)
                         LoginService (UserRepository, PasswordEncoder, TokenService,
                                       RefreshTokenService)
                                        └─ makes dummyHash once here (~230 ms)
                         RegistrationService (UserRepository, PasswordEncoder, Clock)
                         UserProfileService (UserRepository)

SecurityConfig ──▶ SecurityFilterChain (uses the JwtDecoder bean automatically)

prod only: RequiredProdSecrets checks DB_URL, DB_USERNAME, DB_PASSWORD,
           JWT_PRIVATE_KEY, JWT_PUBLIC_KEY  → any missing = startup stops, naming it
```

---

## 2. Every request passes through the same gates

```
HTTP request
   │
   ▼
① RequestIdFilter            adds X-Request-Id, puts it in the log MDC (runs first)
   │
   ▼
② Spring Security filter chain   (rules from SecurityConfig)
   │   • only POST /auth/refresh and /auth/logout (the cookie endpoints, 1d):
   │        OriginCheckFilter: Origin missing or not in cors-allowed-origins → 403
   │        CsrfFilter:        X-XSRF-TOKEN header ≠ XSRF-TOKEN cookie       → 403
   │   • path is public (permitAll)?  register, login, refresh, logout, health, jwks, swagger,
   │     /error → go on
   │   • otherwise: needs "Authorization: Bearer <token>"
   │        no token / bad token  → 401 here, controller never runs
   │        good token            → JwtDecoder (see §5) → caller is "authenticated"
   ▼
③ Controller (api/)          @Valid checks the request record → 400 if invalid
   │
   ▼
④ Service (application/)     the business logic, inside a transaction
   │
   ▼
⑤ Repository (infra/)        SQL to Postgres
   │
   ▼
Response (JSON).  Any ApiException on the way → GlobalExceptionHandler → JSON error (§7)
```

---

## 3. Register: `POST /api/v1/auth/register`

```
Client {email, password, displayName}
   │
   ▼  SecurityConfig: permitAll (public)
RegisterController.register(@Valid RegisterRequest)
   │   RegisterRequest: @Email, @Size(12..72) password, ...   ✗ → 400 VALIDATION_FAILED
   ▼
RegistrationService.register(email, password, displayName)      @Transactional
   ├─ UserRepository.existsByEmailIgnoreCase(email)   yes → EmailAlreadyRegisteredException (409)
   ├─ PasswordEncoder.encode(password)                 bcrypt hash, ~230 ms
   ├─ User.register(email, hash, displayName, clock)   new entity: random UUID, ACTIVE, createdAt
   └─ UserRepository.saveAndFlush(user)                INSERT into users (V2__users.sql)
          └─ race: unique constraint uq_users_email fires → EmailAlreadyRegisteredException (409)
   │
   ▼
RegisterController builds RegisterResponse(id, email, displayName)
   │
   ▼
201 Created {"id": "...", "email": "...", "displayName": "..."}      (never the hash)
```

| File | Uses |
| --- | --- |
| `api/RegisterController` | `RegisterRequest`, `RegisterResponse`, `RegistrationService` |
| `application/RegistrationService` | `UserRepository`, `PasswordEncoder`, `Clock`, `User`, `EmailAlreadyRegisteredException` |
| `domain/User` | `UserStatus`, `Clock` |
| `infra/UserRepository` | `User`; the table from `V2__users.sql` |

---

## 4. Login: `POST /api/v1/auth/login`

```
Client {email, password}
   │
   ▼  SecurityConfig: permitAll (public)
LoginController.login(@Valid LoginRequest, HttpServletRequest, CsrfToken, HttpServletResponse)
   │   ✗ → 400 VALIDATION_FAILED
   │   csrfToken.getToken()  → Spring Security writes Set-Cookie: XSRF-TOKEN=<uuid>; Path=/  (1d)
   │   reads ip (getRemoteAddr) + User-Agent (cut to 255 chars)
   ▼
LoginService.login(email, password, ip, userAgent)         @Transactional (writes since 1c)
   ├─ UserRepository.findByEmailIgnoreCase(email) → Optional<User>
   │
   ├─ empty (unknown email):
   │     PasswordEncoder.matches(password, dummyHash)   ← burn the same ~230 ms
   │     throw InvalidCredentialsException              → 401 UNAUTHENTICATED
   │
   ├─ found, but: no password (social account) / wrong password / status ≠ ACTIVE
   │     throw InvalidCredentialsException              → 401, SAME message, SAME time
   │
   └─ OK → TokenService.issueAccessToken(user)
              ├─ Clock: now
              ├─ SecurityProperties: issuer, audience, accessTokenTtl (15m)
              ├─ claims: sub=user id, iss, aud, iat, exp=now+15m, jti, roles=["USER"]
              └─ JwtEncoder.encode(...)   signs with the PRIVATE key (RS256, kid in header)
     → RefreshTokenService.issueForNewLogin(userId, ip, userAgent)          (1c)
              ├─ 32 bytes SecureRandom → Base64url = raw token (43 chars)
              ├─ RefreshToken.issue(userId, NEW family id, sha256Hex(raw), 7d, ip, ua, clock)
              └─ RefreshTokenRepository.save(...)   INSERT: only the HASH is stored
     → return IssuedTokens(access, raw refresh)
   │
   ▼
LoginController.withRefreshCookie(tokens, response)
   ├─ refreshCookie(raw, 7d) → ResponseCookie rt=<raw>; HttpOnly; SameSite=Strict;
   │                           Path=/api/v1/auth; Max-Age=604800 (+ Secure in prod)
   ├─ response.addHeader(SET_COOKIE, ...)   ADD, not ResponseEntity.header(...): that would
   │                                        REPLACE the XSRF-TOKEN cookie (Spring 7, 1d)
   └─ body LoginResponse(accessToken, "Bearer", 900)
   │
   ▼
200 OK   Set-Cookie: XSRF-TOKEN=...; Path=/              (readable by our frontend's JS)
         Set-Cookie: rt=...; HttpOnly; ...               (never readable by JS)
         {"accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900}
```

| File | Uses |
| --- | --- |
| `api/LoginController` | `LoginRequest`, `LoginResponse`, `LoginService`, `SecurityProperties`, `ResponseCookie` |
| `application/LoginService` | `UserRepository`, `PasswordEncoder`, `TokenService`, `RefreshTokenService`, `User`, `UserStatus`, `InvalidCredentialsException` |
| `application/TokenService` | `JwtEncoder` (from `JwtKeyConfig`), `SecurityProperties`, `Clock` |
| `application/RefreshTokenService` | `RefreshTokenRepository`, `RefreshToken`, `SecurityProperties`, `Clock`, `SecureRandom` |

**What a token looks like:**
```
eyJhbGciOiJSUzI1NiIsImtpZCI6Ii4uLiJ9 . eyJzdWIiOiIuLi4iLCJyb2xlcyI6WyJVU0VSIl19 . <signature>
└── header: alg RS256, kid ──────────┘ └── payload: sub, iss, aud, exp, jti, roles ┘  └ private key ┘
    readable by anyone (Base64)            readable by anyone: NO secrets here        can't be faked
```

---

## 5. Calling a protected endpoint: `GET /api/v1/users/me`

```
Client   Authorization: Bearer eyJ...
   │
   ▼  SecurityConfig: anyRequest().authenticated() → token required
Spring Security (oauth2ResourceServer.jwt) calls JwtDecoder.decode(token)   [JwtKeyConfig]
   ├─ ① alg must be RS256 (alg "none" or HS256 → rejected)
   ├─ ② signature checked with the PUBLIC key            tampered payload → 401
   ├─ ③ JwtValidators.createDefaultWithIssuer(issuer)    expired or wrong iss → 401
   └─ ④ JwtClaimValidator("aud" contains ticketing-api)  token for another service → 401
   │  all OK → the decoded Jwt is stored for this request
   ▼
MeController.me(@AuthenticationPrincipal Jwt jwt)
   │  jwt.getSubject() → user id (from the SIGNED token, not from the URL: no IDOR)
   ▼
UserProfileService.get(userId)                     @Transactional(readOnly = true)
   └─ UserRepository.findById(id).orElseThrow(InvalidCredentialsException)   deleted user → 401
   │
   ▼
200 OK MeResponse {"id", "email", "displayName"}
```

| File | Uses |
| --- | --- |
| `config/SecurityConfig` | (Spring Security); picks up the `JwtDecoder` bean |
| `config/JwtKeyConfig` → `JwtDecoder` | `RSAKey`, `SecurityProperties` |
| `api/MeController` | `MeResponse`, `UserProfileService`, `Jwt` |
| `application/UserProfileService` | `UserRepository`, `InvalidCredentialsException` |

---

## 6. Publishing the public key: `GET /.well-known/jwks.json`

```
Anyone (no token)  ──▶  SecurityConfig: permitAll
   ▼
JwksController.jwks()   uses the RSAKey bean (JwtKeyConfig)
   └─ rsaKey.toPublicJWK()   ← strips the private parts (d, p, q)
   ▼
200 {"keys":[{"kty":"RSA","kid":"...","n":"...","e":"AQAB"}]}
```
Who needs it: other services (Phase 4) download it to verify our tokens themselves.
The `kid` in the JWKS matches the `kid` in every token header.

---

## 6b. Refresh: `POST /api/v1/auth/refresh` (1c)

```
Browser   Cookie: rt=<raw>; XSRF-TOKEN=<t>   X-XSRF-TOKEN: <t>   Origin: http://localhost:5173
          (no Authorization header: the access token has expired)
   │
   ▼  OriginCheckFilter → CsrfFilter (§2): wrong/missing Origin or header → 403, stop  (1d)
   ▼  SecurityConfig: permitAll (the cookie is the proof, checked below)
LoginController.refresh(HttpServletRequest)
   ├─ WebUtils.getCookie(request, "rt")     none → InvalidRefreshTokenException → 401
   ▼
LoginService.refresh(raw, ip, userAgent)    NOT @Transactional (on purpose, see ⚠ below)
   │
   ├─▶ RefreshTokenService.rotate(raw, ip, ua)
   │      @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
   │      ├─ RefreshTokenRepository.findByTokenHash(sha256Hex(raw))   SELECT ... FOR UPDATE (row locked)
   │      │     empty                 → 401
   │      ├─ !isUnused() (used/revoked) → revokeFamily(familyId, now)  UPDATE whole family
   │      │                              → 401, and the UPDATE is COMMITTED (noRollbackFor)
   │      ├─ isExpired(clock)         → 401
   │      └─ OK: RefreshToken.issue(same userId, SAME family, new hash, fresh 7d) → save
   │             current.markReplacedBy(next.id)   (dirty checking writes it at commit)
   │             → Rotation(userId, new raw)       COMMIT → row lock released
   │
   ├─▶ UserRepository.findById(userId).filter(ACTIVE)   gone/blocked → 401
   └─▶ TokenService.issueAccessToken(user)              new 15-min JWT
   │
   ▼
LoginController.withRefreshCookie(...)   same as login: new rt cookie + access token in the body
   ▼
200 OK   Set-Cookie: rt=<NEW raw>   {"accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900}
```

**Token family over time:**
```
login  → R1 (family F)
refresh R1 → R2   (R1.replaced_by = R2)
refresh R2 → R3   (R2.replaced_by = R3)
replay R1  → R1 is used → revokeFamily(F): R1, R2, R3 all revoked → 401 for everyone in F
```

⚠ **Why `LoginService.refresh` has no `@Transactional`:** if it had one, `rotate` would join it,
and the OUTER proxy (default rules) would roll back on the 401 exception, undoing the revoke
despite `noRollbackFor` on `rotate`. The outermost transaction decides.

| File | Uses |
| --- | --- |
| `api/LoginController` | `WebUtils`, `LoginService`, `SecurityProperties`, `InvalidRefreshTokenException` |
| `application/LoginService.refresh` | `RefreshTokenService`, `UserRepository`, `TokenService` |
| `application/RefreshTokenService.rotate` | `RefreshTokenRepository`, `RefreshToken`, `InvalidRefreshTokenException` |
| `infra/RefreshTokenRepository` | `RefreshToken`; the table from `V3__refresh_tokens.sql` |

---

## 6c. Logout: `POST /api/v1/auth/logout` (1d)

```
Browser   Cookie: rt=<raw>; XSRF-TOKEN=<t>   X-XSRF-TOKEN: <t>   Origin: http://localhost:5173
   │
   ▼  OriginCheckFilter → CsrfFilter: forged cross-site logout → 403, family untouched
   ▼  SecurityConfig: permitAll
LoginController.logout(HttpServletRequest, HttpServletResponse)
   ├─ WebUtils.getCookie(request, "rt")      none → skip (still 204)
   ├─ LoginService.logout(raw)
   │     └─ RefreshTokenService.revokeFamilyOf(raw)        @Transactional (the lock needs one)
   │           findByTokenHash(sha256Hex(raw))  [FOR UPDATE]
   │             .ifPresent(t → revokeFamily(t.familyId, now))   unknown token → nothing
   └─ response.addHeader(SET_COOKIE, refreshCookie("", Duration.ZERO))
   ▼
204 No Content   Set-Cookie: rt=; Path=/api/v1/auth; Max-Age=0; ...   → browser deletes it
```
- Same cookie name AND path as at login, or the browser keeps the old cookie.
- The access token is NOT revoked: it dies within 15 minutes (stateless; notes Q25).
- Other devices (other families) stay logged in.

| File | Uses |
| --- | --- |
| `api/LoginController.logout` | `WebUtils`, `LoginService`, `SecurityProperties` |
| `application/RefreshTokenService.revokeFamilyOf` | `RefreshTokenRepository` (`findByTokenHash`, `revokeFamily`) |
| `config/OriginCheckFilter` | `RequestMatcher` (refresh + logout), `SecurityProperties.corsAllowedOrigins` |

---

## 7. When something goes wrong: errors

```
any service/controller throws an ApiException subclass
   │   EmailAlreadyRegisteredException  → 409 EMAIL_TAKEN
   │   InvalidCredentialsException      → 401 UNAUTHENTICATED
   │   InvalidRefreshTokenException     → 401 UNAUTHENTICATED "Please log in again." (1c)
   ▼
GlobalExceptionHandler (web/)
   └─ ProblemDetail JSON: {status, title, detail, code, traceId (= X-Request-Id)}

invalid request body (@Valid fails) → MethodArgumentNotValidException
   └─ GlobalExceptionHandler → 400 VALIDATION_FAILED + errors[{field, message}]

no/bad token → Spring Security answers 401 itself, BEFORE any controller
wrong/missing Origin or CSRF header on refresh/logout → 403, BEFORE any controller (1d)
```

---

## 8. Which test proves which flow

| Flow | Test file (`src/test/java/com/ticketing/...`) |
| --- | --- |
| Register (201, 400s, 409, case-insensitive email) | `identity/RegisterIntegrationTest` |
| Login 200 + token claims, identical 401s, timing | `identity/LoginIntegrationTest` |
| `/users/me` with token, no token, tampered token | `identity/LoginIntegrationTest` |
| JWKS public only, kid matches | `identity/LoginIntegrationTest` |
| Prod: actuator locked (401/404), swagger off, secrets fail-fast, JSON logs | `ProdProfileTest` (dummy keys from `support/TestRsaKeys`) |
| Refresh cookie, hash-only, rotation, no/unknown/expired token, reuse revokes the family, other families unaffected, concurrent refresh has one winner | `identity/RefreshIntegrationTest` (1c) |
| Logout: 204 + cookie deleted, refresh after logout 401, other devices fine, no/unknown cookie 204 | `identity/LogoutIntegrationTest` (1d) |
| CSRF + Origin on refresh/logout (403s, token not used up), XSRF cookie readable, Bearer exempt | `identity/CsrfProtectionIntegrationTest` (1d) |
| Forged access tokens: expired, `alg: none`, wrong audience/issuer, other key → 401 (+ valid control) | `identity/ForgedAccessTokenIntegrationTest` (1d) |
| Tables exist, migrations 1, 2 and 3 applied | `FlywayMigrationIntegrationTest` |
| bcrypt cost measurement | `identity/BcryptCostDrillTest` |

---

## Changelog

| Date | Part | What changed in this map |
| --- | --- | --- |
| 2026-12-07 | 1a + 1b | First version: register, login, access token, `/users/me`, JWKS, prod keys, errors |
| 2026-12-08 | 1c | Refresh tokens: V3 table, new files in the map, beans in §1, refresh in the gates (§2), login now issues the cookie (§4), new §6b refresh flow + family timeline + the transaction trap, new error (§7), new test row (§8) |
| 2026-12-09 | 1d | `OriginCheckFilter` in the map; Origin + CSRF gates in §2; login sends the XSRF cookie and adds (not sets) `rt` (§4); refresh needs CSRF + Origin (§6b); new §6c logout; 403s in §7; 3 new test rows in §8 |
