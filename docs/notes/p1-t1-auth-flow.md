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
│   ├── SecurityConfig.java          the security rules: who may call what
│   ├── JwtKeyConfig.java            the RSA key + JwtEncoder (sign) + JwtDecoder (verify)
│   ├── SecurityProperties.java      settings: issuer, audience, token lifetime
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
    ├── domain/       the data       User entity, UserStatus enum
    └── infra/        the database   UserRepository

resources/
├── application.yml                  ticketing.security.* settings
├── application-prod.yml             prod reads DB_* from environment variables
└── db/migration/V2__users.sql       creates the users table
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
                         LoginService (UserRepository, PasswordEncoder, TokenService)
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
   │   • path is public (permitAll)?  register, login, health, jwks, swagger, /error → go on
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
LoginController.login(@Valid LoginRequest)                 ✗ → 400 VALIDATION_FAILED
   ▼
LoginService.login(email, password)                        @Transactional(readOnly = true)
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
   │
   ▼
LoginController builds LoginResponse(token, "Bearer", SecurityProperties.accessTokenTtl in seconds)
   │
   ▼
200 OK {"accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 900}
```

| File | Uses |
| --- | --- |
| `api/LoginController` | `LoginRequest`, `LoginResponse`, `LoginService`, `SecurityProperties` |
| `application/LoginService` | `UserRepository`, `PasswordEncoder`, `TokenService`, `User`, `UserStatus`, `InvalidCredentialsException` |
| `application/TokenService` | `JwtEncoder` (from `JwtKeyConfig`), `SecurityProperties`, `Clock` |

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

## 7. When something goes wrong: errors

```
any service/controller throws an ApiException subclass
   │   EmailAlreadyRegisteredException  → 409 EMAIL_TAKEN
   │   InvalidCredentialsException      → 401 UNAUTHENTICATED
   ▼
GlobalExceptionHandler (web/)
   └─ ProblemDetail JSON: {status, title, detail, code, traceId (= X-Request-Id)}

invalid request body (@Valid fails) → MethodArgumentNotValidException
   └─ GlobalExceptionHandler → 400 VALIDATION_FAILED + errors[{field, message}]

no/bad token → Spring Security answers 401 itself, BEFORE any controller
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
| Table exists, migrations 1 and 2 applied | `FlywayMigrationIntegrationTest` |
| bcrypt cost measurement | `identity/BcryptCostDrillTest` |

---

## Changelog

| Date | Part | What changed in this map |
| --- | --- | --- |
| 2026-12-07 | 1a + 1b | First version: register, login, access token, `/users/me`, JWKS, prod keys, errors |
| | 1c | (next) refresh token + rotation: new table, refresh endpoint, token family |
| | 1d | (next) logout, CSRF for cookie endpoints, attack tests |
