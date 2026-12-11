# OAuth2, OpenID Connect and PKCE (social login)

## 1. What and Why

- **OAuth2** lets an app act on your behalf at another service (authorization). **OpenID Connect
  (OIDC)** adds who you are (authentication): an **ID token**, a JWT signed by the provider with
  `sub` (your stable id at that provider), `email`, `email_verified`, `iss`, `aud`, `exp`, `nonce`.
- We use the **authorization code flow**: the browser is redirected to Google or Microsoft, you
  log in there (we never see the password), the provider redirects back with a one-time `code`,
  and our server exchanges it server to server for tokens, then validates the ID token (signature
  via the provider's JWKS, `iss`, `aud` = our client id, `exp`, `nonce`).
- Three protections: **`state`** (CSRF for the login redirect itself), **`nonce`** (binds the ID
  token to this login, no replay), **PKCE** (`code_challenge` / `code_verifier`: a stolen `code` is
  useless without the verifier).
- After success we issue OUR tokens: the `rt` cookie, then a redirect to the frontend callback
  page, which calls `/auth/refresh`. Tokens never go in URLs (history, logs, `Referer`).
- Prevents: login CSRF, code interception, replayed ID tokens, and us ever handling third-party
  passwords.

## 2. Minimal How

Files (paths under `apps/ticketing-app/src/main/`):

| File | Role |
| --- | --- |
| `pom.xml` | `spring-boot-starter-oauth2-client` (Security 7.2: PKCE on by default, also for confidential clients) |
| `resources/application-mock-oidc.yml` | local + tests: `google` / `microsoft` registrations, `issuer-uri: ${MOCK_OIDC_URL:http://localhost:8082}/google` |
| `resources/application-real-oidc.yml` | prod (via `spring.profiles.group.prod`): ids/secrets from env; Microsoft `common` endpoints spelled out (no startup call) |
| `resources/application.yml` | `server.servlet.session.cookie`: `http-only`, `same-site: lax`; `ticketing.security.social-login.{success,failure}-redirect` |
| `config/SecurityConfig` | `socialLoginChain` `@Order(1)` on `/oauth2/**`, `/login/oauth2/**`, `IF_REQUIRED` session, `oauth2Login`; API chain `@Order(2)` stateless JWT |
| `identity/internal/api/SocialLoginSuccessHandler` | `OidcUser` → `SocialProfile` → service → `rt` cookie → invalidate session → 302 to SPA |
| `identity/internal/api/SocialLoginFailureHandler` | every failure: invalidate session → 302 to `/login?error=social` |
| `identity/internal/api/RefreshCookies` | ONE writer of the `rt` cookie for password and social login |
| `identity/internal/infra/IdTokenValidationConfig` + `MicrosoftIssuerValidator` | `JwtDecoderFactory<ClientRegistration>` bean: Spring's checks + Microsoft multi-tenant issuer shape and `tid` |
| `config/RequiredProdSecrets` | prod refuses to start without `GOOGLE_/MICROSOFT_CLIENT_ID/SECRET` |

The chain:
```java
@Bean @Order(1)
SecurityFilterChain socialLoginChain(HttpSecurity http,
    AuthenticationSuccessHandler socialLoginSuccessHandler,     // injected by interface
    AuthenticationFailureHandler socialLoginFailureHandler) throws Exception {
  http.securityMatcher("/oauth2/**", "/login/oauth2/**")
      .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
      .authorizeHttpRequests(a -> a.anyRequest().permitAll())
      .oauth2Login(o -> o.successHandler(socialLoginSuccessHandler)
                         .failureHandler(socialLoginFailureHandler));
  return http.build();
}
```
The two URLs Spring serves: `GET /oauth2/authorization/{google|microsoft}` (makes state, nonce, PKCE
verifier; stores them in the session; 302 to the provider) and `GET /login/oauth2/code/{id}`
(checks state, swaps code + verifier + secret, verifies the ID token, calls our handler).

## 3. How It Breaks

| # | Failure | What you'd see |
| --- | --- | --- |
| 1 | Both chains same `@Order` / API chain first | `/oauth2/authorization/google` → 401, login never starts |
| 2 | Session cookie `SameSite=Strict` | return from Google arrives without the session → state not found → every login fails |
| 3 | Default failure handler (`SimpleUrlAuthenticationFailureHandler`) | redirect OK, but the session (stored state) survives a failed try; it even stores the exception in it |
| 4 | No custom success handler | default redirect to `/`; no `rt` cookie, user not in our DB |
| 5 | Tokens in the redirect URL (`/callback?token=...`) | tokens in browser history, server logs, `Referer` headers |
| 6 | `issuer-uri` and the provider is down at startup | `Unable to resolve Configuration with the provided Issuer` → app does not start |
| 7 | Microsoft `common` with no issuer check | Spring skips `iss` when no `issuer-uri`: any issuer accepted |
| 8 | `redirect_uri` not registered exactly at the provider | (real provider) `redirect_uri_mismatch`; (lenient provider) code delivered to an attacker URL |
| 9 | Missing client secret in prod | app starts with literal `${GOOGLE_CLIENT_ID}`, logins fail later at Google, confusing |
| 10 | Exception thrown out of the success handler | a 500 page instead of the friendly error |

## 4. How To Handle

| # | Guard | Proved by |
| --- | --- | --- |
| 1 | social chain `@Order(1)` with `securityMatcher`; catch-all API chain `@Order(2)` | `SocialLoginIntegrationTest` (start redirect) |
| 2 | `same-site: lax` for `JSESSIONID` (ADR-006); `rt` stays Strict | `should_redirectToProviderWithStateNonceAndPkce_when_googleLoginStarts` (asserts `HttpOnly`, `SameSite=Lax`) |
| 3 | own `SocialLoginFailureHandler`: `getSession(false)` → `invalidate()` → redirect | `should_requireNewLogin_when_anAttemptFailed` |
| 4 | `SocialLoginSuccessHandler` + `RefreshCookies` | `should_setRefreshCookieAndRedirectWithoutTokens_when_socialLoginSucceeds` |
| 5 | only the HttpOnly `rt` cookie; SPA calls `/auth/refresh` | same test (`Location` = `/auth/callback`, no query) |
| 6 | prod has no discovery at startup (Google built-in, Microsoft spelled out) | drill 1c (below); `ProdProfileTest` starts offline |
| 7 | `MicrosoftIssuerValidator` added only for `microsoft` without `issuer-uri` | `MicrosoftIssuerValidatorTest` (10, unit) |
| 8 | exact redirect URIs at the provider + state + redirect_uri binding at token endpoint + PKCE + secret | drill 3 (below) |
| 9 | `RequiredProdSecrets` lists the 4 names | `ProdProfileTest` fail-fast test names them |
| 10 | success handler catches `InvalidCredentialsException` → `failureHandler.fail(...)` | `SocialLoginFailureIntegrationTest` (locked users) |

## 5. How To Check

```bash
./mvnw test "-Dtest=SocialLogin*Test,SocialAccountLinkingIntegrationTest,MicrosoftIssuerValidatorTest" "-Dsurefire.failIfNoSpecifiedTests=false"
docker compose --profile core up -d     # mock-oauth2 on :8082 (interactiveLogin)
java -jar apps/ticketing-app/target/ticketing-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
# browser: http://localhost:8080/oauth2/authorization/google  → mock form (username = sub, claims JSON)
curl http://localhost:8082/google/.well-known/openid-configuration   # what Spring reads at startup
```

### 5a. Evidence (2026-12-10 / 2026-12-11)

- Red first: `SocialLoginIntegrationTest` 5/5 red (no chain), Flyway 1/1 red (no V4).
- After B6: `SocialLoginIntegrationTest` 5/5; full `./mvnw verify` 84 tests, `BUILD SUCCESS`.
- 2c: `SocialLoginFailureIntegrationTest` 3 red (session kept after failure, 2 × LOCKED user
  logged in) → 6/6; `MicrosoftIssuerValidatorTest` 10/10.
- Full build at the end of 2c: `Tests run: 106, Failures: 0, Errors: 0`, `BUILD SUCCESS` (after a
  Checkstyle `MagicNumber` fix: always run `verify`, not only `test`).

### 5b. Break-it drills (2026-12-11, notes Q28)

1. **Provider down.** 1a (app running, mock stopped): our app still answered 302; the browser
   showed *can't connect to localhost:8082*: the browser talks to the provider directly. 1c (app
   restarted with the mock stopped): prediction "fails"; actual, bottom of the stack:
   ```
   Caused by: java.lang.IllegalArgumentException: Unable to resolve Configuration with the provided Issuer of "http://localhost:8082/google"
   Caused by: org.springframework.web.client.ResourceAccessException: I/O error on GET request for "http://localhost:8082/google/.well-known/openid-configuration": Connection refused
   ```
   Read Spring startup errors bottom-up. Prod avoids this (no discovery at startup).
2. **Tampered state** (login CSRF): changed `state` to `attacker` on the provider page →
   `http://localhost:5173/login?error=social`. The provider echoed it unchanged: the CLIENT checks
   state, not the provider.
3. **Stolen code via `redirect_uri`**: the lenient mock delivered the code to
   `http://localhost:9999/steal?code=...`. Then:
   ```
   attacker's browser (no session)  → 302 /login?error=social      (state)
   victim's browser (has session)   → 302 /login?error=social      (token endpoint:)
     {"error":"invalid_grant","error_description":"redirect_uri does not match the authorization request"}
   swap without the verifier        → invalid_grant: invalid_pkce: code_verifier is required
   control, redirect_uri untouched  → 302 /auth/callback
   ```
   Five independent layers: registered URIs, state, redirect_uri binding, PKCE, client secret.

## 6. Trade-offs

| Option | Cost |
| --- | --- |
| **Chosen:** Spring `oauth2Login` (authorization code + PKCE + nonce), our own tokens afterwards | a short server session during login (ADR-006); two filter chains |
| Hosted identity (Clerk, Auth0, Cognito) | fastest, but paid at scale, vendor lock-in, less to learn/explain (project rule: no paid services) |
| Stateless login state (encrypted cookie instead of session) | no server session; must write a custom `AuthorizationRequestRepository`, cookie size limits |
| Frontend does the OAuth flow (SPA + PKCE, public client) | no secret, but tokens live in the browser; harder to keep the `rt` HttpOnly model |
| `issuer-uri` everywhere | less config, but the provider becomes a startup dependency (drill 1c) |
| Provider's access token as our session | no own tokens, but we'd validate Google tokens on every call and can't revoke/rotate |

At larger scale: several app instances need the login session shared (sticky sessions or Spring
Session on Redis, revisit in Phase 4, ADR-006); cache provider JWKS (Spring does); monitor the
social-login failure rate per provider; real app registrations need exact production redirect URIs.

## 7. Interview Line

**30 seconds:** Social login uses the OAuth2 authorization code flow with OpenID Connect on top.
The browser goes to Google, the person logs in there, Google sends back a one-time code, and our
server swaps it, together with a secret and a PKCE verifier, for an ID token, which Spring checks
(signature, issuer, audience, expiry, nonce). Then we find or create our own user and give the
browser our usual refresh cookie, so after login the app works exactly as with a password.

**3 minutes:**
1. **Mechanism:** a separate `@Order(1)` filter chain for the OAuth endpoints with a short session
   (state, nonce, PKCE verifier), invalidated on success and failure; a catch-all stateless JWT
   chain for the API. `SameSite=Lax` for that session cookie, or the return from Google breaks.
2. **Three protections:** state (login CSRF: the provider just echoes it, we check it), nonce (ID
   token replay), PKCE (a stolen code is useless). In a drill a stolen code was refused three
   different ways.
3. **A failure I saw:** Spring's default failure handler kept the session after a failed attempt,
   so the genuine callback still worked; a test caught it, fixed with our own failure handler.
4. **Microsoft multi-tenant:** each tenant has its own `iss`, so I validate the shape and that the
   tenant in `iss` equals `tid`, added to Spring's checks.
5. **Operations:** no issuer discovery at startup in prod, so a provider outage only affects social
   login; secrets are fail-fast env vars.
