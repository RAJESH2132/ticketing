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
│   ├── SecurityConfig.java          the security rules: who may call what, CSRF (1d),
│   │                                JwtAuthenticationConverter: roles claim → ROLE_* (P1-T3 3a)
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
    ├── domain/       the data       User, UserStatus, RefreshToken (1c),
    │                                Role, UserRole (P1-T3 3a)
    └── infra/        the database   UserRepository, RefreshTokenRepository (1c),
                                     UserRoleRepository (P1-T3 3a)

resources/
├── application.yml                  ticketing.security.* settings (+ refresh-token-ttl, refresh-cookie)
├── application-prod.yml             prod reads DB_* from env; refresh cookie secure: true
├── db/migration/V2__users.sql       creates the users table
├── db/migration/V3__refresh_tokens.sql   creates refresh_tokens (1c)
├── db/migration/V4__user_identities.sql  social identities, users.email nullable (P1-T2)
└── db/migration/V5__user_roles.sql       user_roles (user_id, role) + backfill USER (P1-T3 3a)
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
   └─ UserRoleRepository.save(UserRole.grant(id, USER, clock))   INSERT into user_roles (P1-T3 3a)
          same transaction: no user without a role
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
| `application/RegistrationService` | `UserRepository`, `UserRoleRepository` (3a), `PasswordEncoder`, `Clock`, `User`, `UserRole`, `EmailAlreadyRegisteredException` |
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
              ├─ UserRoleRepository.findByIdUserId(id) → roles from user_roles, sorted (P1-T3 3a)
              ├─ claims: sub=user id, iss, aud, iat, exp=now+15m, jti, roles=["ADMIN","USER"]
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
| `application/TokenService` | `JwtEncoder` (from `JwtKeyConfig`), `SecurityProperties`, `Clock`, `UserRoleRepository` (3a) |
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
   │  all OK →
   ▼
JwtAuthenticationConverter.convert(jwt)   [SecurityConfig bean, P1-T3 3a; notes p1-t3 Q8]
   │  claim "roles": ["USER","ADMIN"] → authorities ROLE_USER, ROLE_ADMIN (+ FACTOR_BEARER)
   │  no DB lookup: roles come from the signed token
   │  → JwtAuthenticationToken (Jwt + authorities) stored in the SecurityContext for this request
   │  (3b: @PreAuthorize("hasRole('ADMIN')") checks these authorities → 403 if missing)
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
| `config/SecurityConfig` | (Spring Security); picks up the `JwtDecoder` bean; defines the `JwtAuthenticationConverter` bean (3a) |
| `config/JwtKeyConfig` → `JwtDecoder` | `RSAKey`, `SecurityProperties` |
| `api/MeController` | `MeResponse`, `UserProfileService`, `Jwt` |
| `application/UserProfileService` | `UserRepository`, `InvalidCredentialsException` |

---

## 5b. ADMIN-only: grant a role `POST /api/v1/admin/users/{userId}/roles` (P1-T3 3b)

```
Client   Authorization: Bearer eyJ...   {"role": "ORGANIZER"}
   │
   ▼  §5: token checked → JwtAuthenticationConverter → authorities ROLE_USER, ROLE_ADMIN
   │     no/bad token → 401 here (even for URLs that don't exist: nothing leaks)
   ▼
@PreAuthorize("hasRole('ADMIN')") on AdminUserController   [needs @EnableMethodSecurity]
   │  a PROXY in front of the controller checks the authorities BEFORE the method runs
   │  no ROLE_ADMIN → AccessDeniedException → 403 FORBIDDEN (method body never ran)
   ▼
AdminUserController.grantRole(@PathVariable UUID, @Valid @RequestBody GrantRoleRequest)
   │  "SUPERUSER" → Jackson can't make a Role → 400 VALIDATION_FAILED
   │  {} → role null → @NotNull → 400 VALIDATION_FAILED
   ▼
RoleAdminService.grant(userId, role)                @Transactional
   ├─ UserRepository.existsById → no → UserNotFoundException → 404 NOT_FOUND
   └─ UserRoleRepository.existsById((user, role))
         yes → nothing (idempotent; keeps the original created_at)
         no  → save(UserRole.grant(...))  INSERT into user_roles
   ▼
204 No Content.  Bob's NEXT access token (login/refresh) carries the new role (≤ 15 min).
```

| File | Uses |
| --- | --- |
| `api/AdminUserController` | `GrantRoleRequest`, `RoleAdminService`, `@PreAuthorize` |
| `application/RoleAdminService` | `UserRepository`, `UserRoleRepository`, `UserRole`, `Clock`, `UserNotFoundException` |
| `web/GlobalExceptionHandler` | + `AccessDeniedException` → 403, `HttpMessageNotReadableException` → 400 |

The very first ADMIN has no endpoint: it is inserted with SQL.

---

## 5c. My sessions: `GET` / `DELETE /api/v1/users/me/sessions` (P1-T3 3c, ADR-008)

A session = one refresh-token family = one login on one device. Its id = `family_id`.

```
Client   Authorization: Bearer eyJ...
   │
   ▼  §5: token checked → caller authenticated (any role; no token → 401)
MySessionsController            me = UUID(jwt.getSubject())   ← from the SIGNED token, never the URL
   │
   ├─ GET  → SessionService.list(me)                         @Transactional(readOnly = true)
   │          └─ RefreshTokenRepository.findActiveSessions(me, now)
   │               one row per family: the head (replaced_by IS NULL), not revoked, not expired;
   │               startedAt = MIN(created_at) of the family (subquery, no N+1)
   │               → SessionRow (infra/, built by SELECT new; not an entity)
   │          → SessionResponse per row → 200 {"items": [{id, userAgent, ip, startedAt, lastUsedAt}]}
   │            (never a token, hash or user id)
   │
   └─ DELETE /{sessionId} → SessionService.revoke(me, sessionId)       @Transactional
              └─ RefreshTokenRepository.revokeFamilyOfUser(sessionId, me, now)
                   UPDATE ... SET revoked_at = now
                   WHERE family_id = :sessionId AND user_id = :me AND revoked_at IS NULL
              rows changed ≥ 1 → 204          (that device's next refresh → 401)
              rows changed = 0 → SessionNotFoundException → 404 NOT_FOUND
                   = not mine OR doesn't exist OR already revoked: ONE path, ONE answer (no IDOR,
                     no enumeration). /sessions/not-a-uuid → 400 VALIDATION_FAILED
```

Logout (§6c) still uses `revokeFamily(familyId)` without an owner check: safe THERE because the
family comes from the caller's own refresh cookie, never from an id in the URL.

Stateless price: the revoked device's current access token works until its `exp` (≤ 15 min).

| File | Uses |
| --- | --- |
| `api/MySessionsController` | `SessionService`, `SessionResponse`, `SessionsResponse`, `Jwt` |
| `application/SessionService` | `RefreshTokenRepository`, `SessionRow`, `Clock`, `SessionNotFoundException` |
| `infra/RefreshTokenRepository` | + `findActiveSessions`, `revokeFamilyOfUser` |
| `web/GlobalExceptionHandler` | + `MethodArgumentTypeMismatchException` → 400 |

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

## 6d. Social login: Google / Microsoft (P1-T2 part 2a)

**Two filter chains now.** Spring tries them in `@Order`; the first whose matcher fits handles the
request alone.

| Chain | Order | Matches | Session | Who authenticates |
| --- | --- | --- | --- | --- |
| `socialLoginChain` | 1 | `/oauth2/**`, `/login/oauth2/**` | `IF_REQUIRED` (short; `JSESSIONID` HttpOnly, SameSite=Lax) | `oauth2Login` |
| `securityFilterChain` | 2 | everything else | `STATELESS` | Bearer JWT (§2) |

```
Browser (SPA)             Our app (socialLoginChain)                  Google / mock
  | GET /oauth2/authorization/google                                      |
  |------------------------->| Spring: make state, nonce, PKCE verifier   |
  |                          | → keep them in the short session           |
  |<-- 302 Google /authorize?client_id&state&nonce&code_challenge --------|
  |---------------------------------------------------------------------->| person logs in
  |<------------------------ 302 /login/oauth2/code/google?code&state -----|
  |------------------------->| Spring: state matches the session?         |
  |                          | swap code + verifier + client_secret ----->| token endpoint
  |                          |<------------------------- id_token -------|
  |                          | verify signature, iss, aud, exp, nonce     |
  |                          | → SocialLoginSuccessHandler (ours):         |
  |                          |     OidcUser → SocialProfile               |
  |                          |     SocialLoginService.login (1 tx):        |
  |                          |       find (provider, sub) or create        |
  |                          |       user + identity; issue refresh token  |
  |                          |     RefreshCookies.write → Set-Cookie rt    |
  |                          |     session.invalidate()                    |
  |<-- 302 http://localhost:5173/auth/callback (no token in the URL) ------|
  | POST /api/v1/auth/refresh (rt cookie + CSRF + Origin) → §6b → access token
```

| Piece | File | Written by |
| --- | --- | --- |
| Registrations google/microsoft | `application-mock-oidc.yml` (local, tests) / `application-real-oidc.yml` (prod, via the `prod` profile group) | learner |
| Chain wiring + handlers | `config/SecurityConfig.socialLoginChain` | learner (+ fixes) |
| Redirect URLs | `ticketing.security.social-login.*` → `SecurityProperties.SocialLogin` | learner |
| Success handler | `identity/internal/api/SocialLoginSuccessHandler` | learner |
| Same `rt` cookie as password login | `identity/internal/api/RefreshCookies` (also used by `LoginController`) | Claude |
| Find, link or create the user (2b: link only on a verified email; name fallback "User", max 100) | `identity/internal/application/SocialLoginService` | learner |
| Tables | `users` (email now nullable) + `user_identities` (V4) | learner |
| Any check fails (Spring: state, code, cancel; ours: status ≠ ACTIVE) | `identity/internal/api/SocialLoginFailureHandler`: invalidate session → SPA `/login?error=social` | learner (2c) |
| ID-token checks: Spring (signature, exp, aud, exact iss) + Microsoft "common" shape + `tid` check | `identity/internal/infra/IdTokenValidationConfig`, `MicrosoftIssuerValidator` | 2c-2 |

---

## 7. When something goes wrong: errors

```
any service/controller throws an ApiException subclass
   │   EmailAlreadyRegisteredException  → 409 EMAIL_TAKEN
   │   InvalidCredentialsException      → 401 UNAUTHENTICATED
   │   InvalidRefreshTokenException     → 401 UNAUTHENTICATED "Please log in again." (1c)
   │   UserNotFoundException            → 404 NOT_FOUND (P1-T3 3b)
   ▼
GlobalExceptionHandler (web/)
   └─ ProblemDetail JSON: {status, title, detail, code, traceId (= X-Request-Id)}

invalid request body (@Valid fails) → MethodArgumentNotValidException
   └─ GlobalExceptionHandler → 400 VALIDATION_FAILED + errors[{field, message}]
unreadable body (broken JSON, "role": "SUPERUSER") → HttpMessageNotReadableException (3b)
   └─ GlobalExceptionHandler → 400 VALIDATION_FAILED
@PreAuthorize says no → AccessDeniedException (3b)
   └─ GlobalExceptionHandler → 403 FORBIDDEN "You may not do this." (never says WHICH role)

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
| Social login: redirect with state/nonce/PKCE + Lax session cookie; first login creates user + identity; rt cookie + redirect without tokens; same `sub` reuses the user; Google and Microsoft kept apart | `identity/SocialLoginIntegrationTest` (P1-T2 2a) |
| Find-or-create + refresh token in one transaction; unverified email → `users.email` NULL | `identity/SocialLoginServiceIntegrationTest` (P1-T2 2a) |
| Linking (ADR-007): verified email → link to existing user (case-insensitive, user data untouched), Google + Microsoft → one user; unverified → separate user with NULL email (takeover blocked); no email; display-name fallback and cut | `identity/SocialAccountLinkingIntegrationTest` (P1-T2 2b) |
| Failures end cleanly: tampered state, failed attempt ends the session, replayed callback, cancel at provider, LOCKED user (link rolled back), returning user now LOCKED → error page, no `rt` | `identity/SocialLoginFailureIntegrationTest` (P1-T2 2c) |
| Microsoft multi-tenant issuer: shape, host, v2, tenant == tid; Spring checks kept | `identity/internal/infra/MicrosoftIssuerValidatorTest` (P1-T2 2c, unit) |
| Roles: USER on register / social create (not twice on link), CHECK + PK on `user_roles`, real roles in the token, new role only in the next token (refresh), claim → `ROLE_*` authorities | `identity/UserRolesIntegrationTest` (P1-T3 3a) |
| Role matrix: ANONYMOUS / USER / ORGANIZER / ADMIN × `/users/me`, admin grant, JWKS → 401/403/200/204 (+ `FORBIDDEN` code) | `identity/RoleMatrixIntegrationTest` (P1-T3 3b) |
| Admin grant: 204, idempotent, next token has the role, USER → 403 and nothing changes, unknown user 404, bad/missing role 400; mass assignment on register ignored | `identity/AdminRoleGrantIntegrationTest` (P1-T3 3b) |
| My sessions: only mine listed, no tokens/hashes, one entry per login, logged-out hidden; revoke mine → that device 401, others fine; IDOR: someone else's id → 404 and they stay logged in, identical to a random id; already revoked 404; non-UUID 400 (+ 2 matrix rows) | `identity/MySessionsIntegrationTest` (P1-T3 3c) |
| Tables exist, migrations 1 to 5 applied | `FlywayMigrationIntegrationTest` |
| bcrypt cost measurement | `identity/BcryptCostDrillTest` |

---

## Changelog

| Date | Part | What changed in this map |
| --- | --- | --- |
| 2026-12-07 | 1a + 1b | First version: register, login, access token, `/users/me`, JWKS, prod keys, errors |
| 2026-12-08 | 1c | Refresh tokens: V3 table, new files in the map, beans in §1, refresh in the gates (§2), login now issues the cookie (§4), new §6b refresh flow + family timeline + the transaction trap, new error (§7), new test row (§8) |
| 2026-12-09 | 1d | `OriginCheckFilter` in the map; Origin + CSRF gates in §2; login sends the XSRF cookie and adds (not sets) `rt` (§4); refresh needs CSRF + Origin (§6b); new §6c logout; 403s in §7; 3 new test rows in §8 |
| 2026-12-11 | P1-T2 2a | New §6d social login: two filter chains, the full redirect dance, which file does what; 2 new test rows in §8; migrations 1 to 4 |
| 2026-12-11 | P1-T2 2b | §6d: SocialLoginService now links on a verified email; new test row for linking rules in §8 |
| 2026-12-11 | P1-T2 2c-1 | §6d: own failure handler (invalidates session), status check on social login; new failure test row in §8 |
| 2026-12-11 | P1-T2 2c-2 | §6d: ID-token validation row (Microsoft issuer shape + tid); new unit-test row in §8 |
| 2026-12-13 | P1-T3 3a | §0: Role, UserRole, UserRoleRepository, V4 + V5; §3 register grants USER; §4 TokenService reads real roles; §5 new JwtAuthenticationConverter step (roles → ROLE_*); §8 roles test row, migrations 1 to 5 |
| 2026-12-13 | P1-T3 3b | New §5b admin grant flow (@PreAuthorize proxy, idempotent grant); §7 404 NOT_FOUND, 403 FORBIDDEN, unreadable body 400; §8 matrix + admin grant rows |
| 2026-12-13 | P1-T3 3c | New §5c my sessions (owner in the WHERE → 0 rows → 404; SessionRow projection); §8 sessions row |
