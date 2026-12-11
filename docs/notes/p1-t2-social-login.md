# P1-T2 Google and Microsoft login: questions and answers

Every question asked during P1-T2, with the answer. Branch `phase1/social-login`.

## Q1. Check questions: linking by email; tokens in URLs (2026-12-10)

1. **An attacker registers your email (unverified) at a provider and logs in to us with it. What
   goes wrong if we link by email alone?**
   **Learner:** "The attacker takes over my account." **Correct.** Mechanism: the attacker's
   provider identity gets attached to YOUR existing account; from then on they log in as you with
   their own provider password, never needing yours. So: link only when the provider reports
   `email_verified = true`; the identity key is (provider, `sub`), never the email.
2. **Why does the callback page call `/auth/refresh` instead of `/callback?token=eyJ...`?**
   **Learner:** "Tokens in the URL leak into history." **Correct.** URLs also land in server and
   proxy logs and in the `Referer` header sent to other sites; a 15-minute access token read from
   any of them is enough to act as you. Cookie + POST `/auth/refresh` keeps tokens out of URLs.

## Q2. Decision 1: where does the login state live during the redirect? (ADR-006)

**Learner:** "Do what is correct for our project; document the questions, explanations and
concepts in detail." (2026-12-10)

### The problem in plain words
Social login is a **round trip through the browser**, and our server must remember something
between leaving and coming back:
```
 our app                         browser                        Google
   │ 1. make state S, nonce N,       │                              │
   │    secret code_verifier V,      │                              │
   │    challenge C = SHA256(V)      │                              │
   │ ─── 302 to Google (S, N, C) ───▶│ ───────────────────────────▶ │
   │                                 │      2. you log in AT Google │
   │ ◀── 3. back: /login/oauth2/code/google?code=X&state=S ──────── │
   │ 4. is S the state I made?  (else: forged login = login CSRF)   │
   │ 5. send X + V to Google    (PKCE: proves WE started this)  ──▶ │
   │ ◀────────────────────── ID token (nonce N inside) ──────────── │
   │ 6. is N the nonce I made?  (else: replayed ID token)           │
```
Between 1 and 4 the server must remember **S, N and V**. V is a secret (if an attacker learned it,
PKCE would protect nothing). Spring keeps them in an `AuthorizationRequestRepository`; by default
that is the **HTTP session**. But our API is stateless: no sessions.

### The three protections, one line each
- **state**: a random value we send and expect back. Stops an attacker from making YOUR browser
  finish THEIR login (login CSRF: you'd end up inside the attacker's account).
- **nonce**: a random value Google copies into the ID token. Stops an old ID token from being
  replayed into a new login.
- **PKCE** (code_verifier / code_challenge): we send only the hash C at the start and the secret V
  at the end. Someone who steals the one-time `code` X (from a log, a malicious app) can't use it
  without V.

### The options
| Option | Good | Bad |
| --- | --- | --- |
| **Short session, separate chain (chosen)** | built into Spring; the session lives seconds, only on `/oauth2/**` and `/login/oauth2/**`; rest stays stateless | several instances later need sticky routing or Spring Session + Redis |
| Encrypted cookie (custom repository) | fully stateless, any instance | our own crypto code: encrypt, sign, expire, size; more risk |
| Session for the whole API | simple | statelessness lost everywhere for a few seconds of need |

### Why "short session" is right for us now
One instance until Phase 4, Spring does the security-critical parts, and we already have Redis for
the day we need a shared session store. The decision is recorded with a "revisit in P4" note.

### Two filter chains
```
request ─▶ Chain 1 (@Order(1))  matches /oauth2/** and /login/oauth2/** only
              oauth2Login(), session allowed for the login dance, invalidated on success
        └▶ Chain 2 (existing)    everything else: STATELESS, Bearer + cookie endpoints (P1-T1)
```
Spring picks the **first chain whose matcher fits**, so Chain 1 must match only its own paths.

### Why the session cookie is SameSite=Lax, not Strict
Step 3 is a redirect **from Google's site** to ours. A `Strict` cookie is never sent on a request
that starts on another site, so we couldn't find S, N, V and the login would always fail. `Lax`
is sent on top-level GET navigations (exactly step 3) but still not on cross-site POSTs, images or
iframes. (Our `rt` cookie stays `Strict`: it is only ever used by our own frontend's POSTs.)

## Q3. Decision 2: who is this person, when do we link, and what email do they get? (ADR-007)

**Learner:** "Do as per industry standard; document in detail." (2026-12-10)

### Identity vs email
- **Identity** = (provider, `sub`). `sub` is the provider's permanent id for you: never changes,
  never reused. New table `user_identities`, UNIQUE (provider, provider_subject). One user can have
  several identities.
- **Email** is a contact detail, not an identity: it changes, gets recycled, and unverified ones can
  be typed by anyone. Google sends `email_verified`; Microsoft may send no email, or an unverified
  one.

### The rules (what happens on a social login)
```
look up (provider, sub)
  found → that user, done (never look up by email first)
  not found →
    email verified AND a user has that email  → LINK: add identity to that user
    email verified, no such user              → new user WITH that email + identity
    email unverified (match or not)           → new user, email NULL + identity
    no email at all                           → new user, email NULL + identity
status ≠ ACTIVE → no tokens
```

### Why the unverified email is NOT stored on the user
`users.email` is UNIQUE. If the attacker's new account stored `victim@mail.com` (unverified):
1. the **real owner** could never register with their own email (409 "email taken");
2. "forgot password" emails for that address could reach the attacker's account.
So `users.email` holds only trusted emails (typed at local registration, or verified by the
provider). An unverified one lives only on the identity row, marked `email_verified = false`.

### Why making users.email nullable is safe
- Postgres allows many NULLs in a UNIQUE column, so "one account per email" still holds.
- Local login uses `findByEmailIgnoreCase`, which never matches NULL.
- Later code that sends mail (Phase 3) must handle "no email".

### Industry practice
Linking on a **verified** email and keying on the provider subject is what the major identity
platforms do by default. The alternative "complete your profile" step (ask for an email and verify
it by mail) can be added on top later, with the frontend (P1-T11): it would fill the NULL email.

## Q4. "I don't know OAuth2, OIDC, PKCE. I thought OAuth is what provides a JWT to log in."

**Learner:** "Are they different, or different steps? I used to think OAuth is what provides the
JWT to log in; I mostly used Clerk, so I don't know the flow and terms." (2026-12-10)

Answered in a full beginner guide: `docs/notes/p1-t2-oauth2-oidc-pkce-explained.md`. Short version:
- They are **layers**, not alternatives: OAuth2 (authorization, access token) → OIDC on top (login,
  ID token = a JWT about the user) → PKCE (a safety add-on for the code exchange).
- Plain OAuth2 is not login and its access tokens need not be JWTs; the login JWT is OIDC's ID
  token. We read it once, then issue **our own** tokens (P1-T1).
- Clerk did all of this for you (client toward Google, users table, linking, its own JWT). In
  P1-T2 we build what Clerk did.

## Q5. Setting up and exploring mock-oauth2-server by hand (2026-12-10)

**Learner:** "Since I'm new to the mock OAuth server, help me do the setup instead of doing it for
me; and tell me if we need to set it up every time."

### Do we need to set it up every time? No.
| Situation | What to do |
| --- | --- |
| Normal day | Start Docker Desktop; the container restarts itself (`restart: unless-stopped`); else `docker compose --profile core up -d` |
| Tests | nothing: Testcontainers starts its own fresh copy per run |
| Running the app locally (from 2a) | the mock must be up BEFORE the app starts (the app reads its discovery document at startup) |
| Configuration | once, in `infra/compose/docker-compose.yml` |

Nothing to register: any `client_id` / `client_secret` is accepted, and any path is an issuer
(`/google`, `/microsoft`, ...). State is in memory; a restart just forgets old codes.

### The one-time change
```yaml
  mock-oauth2:
    environment:
      JSON_CONFIG: '{"interactiveLogin": true}'   # show a login form instead of auto-login
```
`docker compose --profile core up -d mock-oauth2` recreates it with the new config.

### What the learner did (guide section 4, by hand)
1. Discovery: `http://localhost:8082/google/.well-known/openid-configuration` (`issuer`,
   `authorization_endpoint`, `token_endpoint`, `jwks_uri`).
2. Authorization request in the browser with `state`, `nonce`, `code_challenge` (RFC 7636 example
   pair); the form: `username` → becomes `sub`; `claims` JSON → `email`, `email_verified`, `name`.
3. Redirect to `localhost:9999/callback?code=...&state=my-state-123` (page fails to load: fine).
4. Token exchange with curl (`code` + `code_verifier` + client id/secret) → `id_token`,
   `access_token`, `refresh_token`.
5. Decoded ID token: `{"sub":"ana-google-id","email":"ana@example.com","email_verified":true,
   "nonce":"my-nonce-456","aud":"ticketing","iss":"http://localhost:8082/google","tid":"google",...}`
   - `sub` = the username typed; `email*`/`name` = the claims typed; `nonce` = copied from the
     authorize URL; `aud` = our client_id; `iss` = the issuer path; header `kid: google`, RS256.

### Experiments
- Same code twice → `{"error":"invalid_grant","error_description":"unknown or already-used
  authorization code"}`: codes are one-time.
- A truncated code → the same error.
- (Mock differs from Google: its access token is a JWT with `aud: default`; Google's is opaque.)

### For the automated tests
The login form is `<form method="post">` with no `action` → it POSTs to the same authorize URL;
fields `username` (required) and `claims` (optional JSON). The tests submit it the same way.
- **Wrong `code_verifier`, same length (43)** → `{"error":"invalid_grant","error_description":"invalid_pkce:
  code_verifier does not compute to code_challenge from request"}`: the mock enforces PKCE like
  Google, so our tests can rely on it.
- **Verifier of 42 characters** → `invalid_request`: "The code verifier must be at least 43
  characters" (RFC 7636: 43-128). Typing a "changed" value by hand removed a character twice;
  build it in the shell (`"${V%?}Q"`, `${#V}` = length) or paste a checked value.

| Attempt | Mock's answer | Rule |
| --- | --- | --- |
| right verifier | tokens | SHA-256(V) == challenge |
| 42 chars | `invalid_request` | length 43-128 |
| 43 chars, 1 letter wrong | `invalid_grant` (`invalid_pkce`) | hash mismatch |
| same code twice | `invalid_grant` (already used) | one-time codes |

## Q6. "I didn't understand the hand exploration. Must I understand it now? And what changes for real Google/Microsoft?" (2026-12-10)

**Answer: not the curl details now.** In the app Spring does every step automatically; what's needed
now is the story and the fact that OUR code only starts at the end.

### The exploration as a story (you played our backend AND the user; the mock played Google)
| # | What you did | Real life |
| --- | --- | --- |
| 1 | opened `.../google/.well-known/openid-configuration` | our app reads Google's "menu" of addresses at startup |
| 2 | opened `.../google/authorize?...` in the browser | user clicks "Login with Google": our app sends the browser to Google |
| 3 | typed username + claims | the user logs in AT Google (we never see the password) |
| 4 | browser jumped to `localhost:9999/callback?code=...` | Google sends the user back with a one-time ticket (`code`) |
| 5 | curl to `/token` with the code | our backend swaps the ticket for the ID token, server to server |
| 6 | decoded the ID token | we learn who it is; then find/create the account |

- **Where the code came from:** the browser's address bar in step 4; the mock made it after login and
  put it in the redirect URL (port 9999 had nothing running, so the page failed but the URL showed).
  In the app, `redirect_uri` points at OUR app, so Spring catches it automatically.
- **Why that `code_verifier`:** the PKCE secret; step 2 sent only its fingerprint (`code_challenge`).
  We used the fixed example pair from RFC 7636. Spring makes a new random secret per login.
- In the app: click → Google → back → Spring swaps and validates → **our code** (find/create user,
  cookie, redirect). About one second, no typing.

### Real Google/Microsoft: configuration, not code
- Google Cloud Console: consent screen (Testing mode, own Gmail as test user) → OAuth client ID
  (Web application) → redirect URI exactly `http://localhost:8080/login/oauth2/code/google` →
  client ID + secret.
- Microsoft Entra → App registrations: any org + personal accounts → Web redirect URI
  `http://localhost:8080/login/oauth2/code/microsoft` → client secret → client ID + secret.
- Project: profile `real-oidc` instead of `mock-oidc`; real provider addresses in
  `application-real-oidc.yml`; `GOOGLE_CLIENT_ID/SECRET`, `MICROSOFT_CLIENT_ID/SECRET` in `.env`
  (never in git). Java code unchanged.
- Real-world differences handled in 2c: Microsoft's per-organisation issuer; Microsoft's missing or
  unverified email (rules from 2b).
- SPEC: one manual login with real accounts at the end of P1-T2 (optional, together, after 2c).

## Q7. What is the code_verifier, how do we get it, and is it the client secret? (2026-12-10)

**Learner:** "What is this code verifier and how will we get it? Client id is the provider's client
id; is the code verifier the client secret?" **No: two different secrets.**

| | `client_id` | `client_secret` | `code_verifier` |
| --- | --- | --- | --- |
| What | our app's public name at Google | our app's password at Google | one-time secret for ONE login |
| Created by | Google, at app registration | Google, at app registration | Spring, when the user clicks "Login" |
| How we get it | Google Console → env `GOOGLE_CLIENT_ID` | Google Console → env `GOOGLE_CLIENT_SECRET` | we don't: Spring generates it randomly |
| Lives | years | months/years | seconds |
| Same every login? | yes | yes | no, new per click |
| Secret? | no (in the URL) | yes (server only, never in git) | yes (only its SHA-256 leaves first) |
| Proves | "the ticketing app" | "really the ticketing app" | "the SAME login that started a moment ago" |

**Spring's automatic steps:** V = 32 random bytes (43 chars) → C = SHA-256(V) → V kept in the short
login session (ADR-006) → browser sent with C → on return: POST /token with code + V + client
id/secret → Google checks SHA-256(V) == C → tokens → V forgotten. Never configured or typed by us;
the fixed pair in the hand exercise was only because humans can't compute SHA-256 by heart.

**Why both:** a thief with a stolen code (and even our client secret) still lacks this login's V.
Mobile/SPA apps can't keep a client secret at all (anyone can unpack the app), which is why PKCE was
invented; now recommended for all clients and on by default in Spring Security 7.2.

Analogy (parcel pickup): client_id = company name on the account; client_secret = the company's
account password; code_verifier = the one-time PIN for this one parcel.

## Q8. Where is the client secret used, and how can the provider know our code_verifier? (2026-12-10)

### The client secret: one place only
Step 5, the server-to-server token request; never in the browser, never in a URL.
```
.env GOOGLE_CLIENT_SECRET → application-real-oidc.yml
  spring.security.oauth2.client.registration.google.client-secret: ${GOOGLE_CLIENT_SECRET}
  → Spring's ClientRegistration
  → POST https://oauth2.googleapis.com/token
       Authorization: Basic base64(client_id:client_secret)   ← here only
       code=X & code_verifier=V & redirect_uri=...
```
We write no code for it; Spring adds it. In the hand exercise: `-d client_secret=anything`.

### The code_verifier: the provider never knows it in advance
```
Step 2 (via browser): code_challenge = C = SHA-256(V)   → Google notes "code X goes with C"
Step 5 (direct):      code = X, code_verifier = V        → Google: SHA-256(V) == C ? tokens : invalid_pkce
```
SHA-256 is one-way: V → C is easy, C → V is practically impossible. So C may travel openly; only the
party that made V can later show a V that fits. Padlock analogy: we hand over a locked padlock (C),
later show the key (V). Seen in the experiment: right V → tokens; one letter off → `invalid_pkce`.

| | browser sees? | step | made by | lives |
| --- | --- | --- | --- | --- |
| client_id | yes | 2, 5 | Google (once) | years |
| code_challenge C | yes | 2 | Spring (per login) | seconds |
| code X | yes | 4 → 5 | Google (per login) | ~1 min, one use |
| code_verifier V | NO | 5 | Spring (per login) | seconds |
| client_secret | NO | 5 | Google (once) | months/years |
- **Learner's summary (confirmed):** "Google knows it while the user logs in, and when the server
  swaps code + secret it is used to verify the request." Precisely: at login Google stores only the
  fingerprint C, tied to the code it issues; at the swap our server sends V and Google checks
  SHA-256(V) == C.

## Q9. What does Google return at swap time? (2026-12-10)

A JSON token response: `access_token` (key for Google's APIs; opaque at Google), **`id_token`**
(signed JWT: `sub`, `email`, `email_verified`, `name`, `iss`, `aud`, `exp`, `nonce`), `expires_in`,
`token_type: Bearer`, `scope`; a `refresh_token` only if "offline access" is requested (we don't).
- We use the **ID token**: Spring validates it (signature, iss, aud, exp, nonce); our code reads `sub`
  and email (B4).
- The access token: Spring may call Google's userinfo once with it; then discarded. Our API never
  accepts Google's tokens.
- Errors instead of tokens: used code / wrong verifier → `invalid_grant`; expired code, wrong secret,
  wrong redirect_uri → error → failed login → our failure handler (2c).
- The mock's response had the same shape (plus a refresh_token and a JWT access token).
- After the swap Google is done; we issue OUR tokens (rt cookie → /auth/refresh).

## Q10. "Now email can be NULL; how is a user created then?" (2026-12-10)

For a social user the **identity row** identifies them, not the email; a user row without email is
still a complete user.

| Sign-up | `users.email` | Why |
| --- | --- | --- |
| password (P1-T1) | always | `RegisterRequest` keeps `@NotBlank @Email` → 400 before the DB; nullable column changes nothing |
| Google/Microsoft, verified email | the verified email | trusted |
| Google/Microsoft, unverified or no email | NULL | not trusted (ADR-007) |

Example: Microsoft, `sub = ms-7731`, `name = Ravi`, no email →
`users (id u-42, email NULL, password_hash NULL, display_name Ravi, ACTIVE)` +
`user_identities (user_id u-42, MICROSOFT, ms-7731, email NULL, email_verified false)`.

Next login: `WHERE provider = 'MICROSOFT' AND provider_subject = 'ms-7731'` → u-42 → rt cookie.
The UNIQUE (provider, provider_subject) pair is the social users' login key (as email is for password
users). They can't use a password login or receive mail until a later "complete profile" step
(P1-T11) adds and verifies an email. Display-name fallback when no `name`: decided in 2b.
- **"But V2 says NOT NULL; how will it accept NULL?"** Today it won't. V4 changes the rule with
  `ALTER TABLE users ALTER COLUMN email DROP NOT NULL` (blank A). Never edit V2 (applied; Flyway
  checksum, P0-T3); a NEW migration changes the existing table. Before V4: "null value in column
  email violates not-null constraint"; after: accepted. UNIQUE still works (NULL never equals NULL,
  so many NULLs, no two equal real emails). The `User` entity maps email without
  `nullable = false`, so Hibernate sends NULL. Password registration still requires an email
  (`@NotBlank @Email`).

## Q11. Why two tables, which is the main one, and when is each used? (2026-12-10)

- **`users` (main)** = one person / account in OUR system. **`user_identities`** = one way that
  person logs in through a provider. One-to-many: a person with several keys to the same house.
- Example: `users u-1 (ana@gmail.com, password hash)` + identities `(u-1, GOOGLE, 109876...)`,
  `(u-1, MICROSOFT, ms-4411)`: every way in ends as u-1 (same bookings, same profile).

| Situation | Table | How |
| --- | --- | --- |
| password login | `users` only | `findByEmailIgnoreCase` + `password_hash` (P1-T1) |
| Google/Microsoft login | `user_identities` first, then `users` | (provider, sub) → user_id → user; first login creates both |
| everything after login | `users` only | JWT `sub` = users.id; /users/me, roles, status, bookings |
| blocking a user | `users` | status on the person blocks every way in |

**Why not `users.google_sub`, `users.microsoft_sub`?** A schema change per new provider; mostly-NULL
columns; no place for each provider's own email/email_verified; the "same sub at two providers =
two people" rule becomes one constraint UNIQUE (provider, provider_subject). Normalization: one
thing per table, linked by a foreign key. Clerk does the same internally (user + external accounts).

## Q12. "If a user logs in with different methods, do they become new users?" (2026-12-10)

**Not always:** same user only when we can PROVE it is the same person, by a verified email (ADR-007,
built in 2b). Ana registered with a password as ana@gmail.com → u-1:

| Ana logs in with | Provider says | Result |
| --- | --- | --- |
| Google | ana@gmail.com, verified | same user u-1 (identity linked) |
| Microsoft (personal) | ana@gmail.com, verified | same user u-1 |
| Microsoft (work) | ana@company.com, verified | new user (different email) |
| Microsoft | ana@gmail.com, NOT verified | new user, email NULL (could be an attacker) |
| Microsoft | no email | new user, email NULL |
| Google again | sub already known | u-1, by (provider, sub) |

Deliberate trade-off: an occasional duplicate account (annoying, fixable) vs account takeover
(disaster). Fix for duplicates later: "connect another account" while logged in → we know it's
her → add an identity row to u-1 even without a verified email (separate feature, ADR-007).

## Q13. What are `provider` and `provider_subject`, and where do the values come from? (2026-12-10)

Both come from the login itself; our code reads them when the user returns (B4/B5).
- **provider** = which company: the button/URL used. `/oauth2/authorization/google` → back at
  `/login/oauth2/code/google`; "google" is the registration id from OUR config (B3). Spring:
  `authentication.getAuthorizedClientRegistrationId()` → "google" → enum `Provider.GOOGLE` → stored
  as text `GOOGLE`.
- **provider_subject** = the `sub` claim of the validated ID token: the provider's permanent id for
  the person (survives email/name changes). Spring: `oidcUser.getSubject()`; also `getEmail()`,
  `getEmailVerified()`, `getFullName()` → identity email, email_verified, users.display_name.
- Seen in the hand exercise: username typed `ana-google-id` became `sub`; `/google` = provider. Tests
  do the same and assert `WHERE provider = 'GOOGLE' AND provider_subject = ?`.

## Q14. "I also need GitHub. Will this support it?" (2026-12-10)

Yes for the data model and linking rules; but GitHub is **plain OAuth2, not OIDC**:
| | Google / Microsoft | GitHub |
| --- | --- | --- |
| protocol | OIDC | OAuth2 only |
| ID token / nonce / ID-token signature | yes | no |
| who | `sub` in the ID token | API call `GET https://api.github.com/user` → numeric `id` |
| email + verified | in the ID token | API call `GET /user/emails` (scope `user:email`) → `verified` flag |
| Spring | `OidcUser` | `CommonOAuth2Provider.GITHUB`, an `OAuth2User` |

Needed: enum `GITHUB`; `provider_subject` = GitHub's numeric `id` (never `login`: renamable and
reusable, like emails); same linking rule (verified email only); config `github` registration
(scope `read:user, user:email`); success handler handles `OidcUser` AND `OAuth2User` + fetch verified
emails; tests need a stub for `/user` and `/user/emails` (mock-oauth2-server is OIDC only).
Recommendation: add as step **2e**, after Google + Microsoft, with an ADR (SPEC lists only Google and
Microsoft; deviations are recorded). The B1/B2 design already fits.
- **Decision (2026-12-10):** GitHub left out for now ("leave GitHub for now"); not step 2e.

## Q15. Why `User.registerSocial`, and why is it `static`? (2026-12-10)

- **What:** creates a new `User` for a first Google/Microsoft login; called by `SocialLoginService`
  (B4): `User.registerSocial(email, "Ana", clock)` → `users.save(...)`.
- **Why static:** an instance method needs an existing object (`user.getEmail()`); this one MAKES the
  object, so it belongs to the class: `User.registerSocial(...)`. A static method that creates
  objects = a **static factory method** (a constructor with a name).
- **Why a factory, not `new User(...)`:** the constructor is `protected` "for JPA only" (Hibernate
  uses it when LOADING rows). The factory guarantees a valid user (id, ACTIVE, createdAt always
  set) and names the intent (`register` = password sign-up, `registerSocial` = social sign-up).
- **Why not `register(email, null, ...)`:** `null` at the call site is unclear; "social users have no
  password" lives in one place; callers can't pass a hash by mistake.
- Same pattern: `RefreshToken.issue(...)`, `UserIdentity.link(...)` (DDD style: protected JPA
  constructor + named static factories).

## Q16. B2 review: two bugs that passing tests did not catch (2026-12-10)

- **"All tests passed" only proves what the tests exercise:** nothing calls the B2 code until B4.
- **Bug 1, same-name import (6th time):** `UserIdentityRepository` imported `java.security.Provider`
  (Java's cryptography provider) instead of our enum `com.ticketing.identity.internal.domain.Provider`.
  It compiled; B4's `findByProviderAndProviderSubject(Provider.GOOGLE, sub)` would not. Rule: among
  same-named classes, pick the `com.ticketing...` one unless you know otherwise.
- **Bug 2, argument order:** `registerSocial` called `register(email, email, displayName, clock)`; the
  2nd parameter is `passwordHash`, so the email would be stored as a password hash. That breaks
  `LoginService`'s "`password_hash == null` = social-only account" rule, and the test
  `should_createUserAndGoogleIdentity_when_firstGoogleLogin` (asserts NULL) would fail later, far
  from the cause. Fix: `null` for the hash.

## Q17. `application-prod.yml` and `application-real-oidc.yml`: are both used? (2026-12-10)
**Yes, both.** In prod we start the app with only `prod`, and the **profile group** in
`application.yml` (added in Phase 0, SPEC 4.2) switches on the rest:
```yaml
spring.profiles.group:
  prod:  [real-oidc, redis-ratelimit, observability]
  local: [mock-oidc, mock-payment, mailpit, redis-ratelimit]
```
`SPRING_PROFILES_ACTIVE=prod` → active = `prod, real-oidc, redis-ratelimit, observability` →
Spring loads `application.yml`, then `application-prod.yml`, `application-real-oidc.yml`, ...;
later files override earlier ones for the same key. `ProfileGroupsTest` proves this.

| File | Answers the question | Contains |
| --- | --- | --- |
| `application.yml` | defaults for every environment | session cookie, redirects, TTLs |
| `application-prod.yml` | "where am I running?" (environment) | DB from env, `secure: true`, JSON logs |
| `application-real-oidc.yml` | "who plays Google/Microsoft?" (feature) | real client ids, Microsoft endpoints |
| `application-mock-oidc.yml` | same feature, other answer | mock issuer URLs |

**Why split by feature, not one big prod file:** the same switch is reused by other environments.
`local` and `docker` both pick `mock-oidc`; tests pick `it` + `mock-oidc`; a staging environment
could pick `real-oidc` without copying it. Exactly one of mock/real is on, and the group makes it
impossible to forget (`ProfileGroupsTest` checks prod never contains `mock-oidc`).

## Q18. B3 review: the same-name trap twice in one field (2026-12-10)
The field `socialLogin` in `SecurityProperties` got the wrong type twice:
1. `OAuth2ClientProperties.Provider` (IDE auto-import). It compiles and starts, but Spring
   **ignores unknown keys** when binding, so `success-redirect`/`failure-redirect` vanish and the
   redirect is `null` only at runtime (B5). Silent: the worst kind of bug.
2. `identity.internal.domain.Provider` (our enum). An enum holds one word, not two URLs, so binding
   fails at startup; and `config` must not reach into another module's `internal` package.

Fix: the type is the nested record written for that YAML block, `SocialLogin`, with **no import**
(same file, like `RefreshCookie`). Rule: YAML block `x-y:` → field `xY` → type = your own record.
Proof after fix: ProdProfileTest 13, ProfileGroupsTest 2, LoginIntegrationTest 8, Flyway 1, all
green. The `ERROR ... Application run failed` line in the log is expected: it is the fail-fast
test proving prod refuses to start without the secrets.

## Q19. B4 review: service correct, test bug with `citext` (2026-12-10)
- All blanks right: `@Transactional`, `findByProviderAndProviderSubject`, `issueForNewLogin`,
  verified-email ternary, `user.getId()` for the identity.
- `profile.emailVerified ? profile.email : null` compiles: a nested record's private fields are
  visible inside the enclosing class. Prefer the accessors `profile.emailVerified()` /
  `profile.email()`: same as the rest of the code, and it still works if the record moves out.
- First run 2/3 red, cause in MY test: `email` is `citext`, so JDBC returns a `PGobject`, which
  never `equals` a `String` (the message shows the same text, once without quotes). Fix: select
  `email::text AS email`. Lesson: "expected X but was X" = same text, different type.
- After fix: `Tests run: 3, Failures: 0, Errors: 0` (SocialLoginServiceIntegrationTest).

## Q20. B4 check questions (2026-12-10)
1. *Returning Google user: how many rows inserted, where?* Learner: "one row in user_identities".
   **Not quite:** zero there (the identity was found). Exactly **one row in `refresh_tokens`**
   (a new token family for this login). `users` and `user_identities` are only read.
2. *`.orElse(createUser(profile))`?* Learner: "would run createUser every time". **Correct.**
   Worse than a duplicate: for a returning user it inserts a 2nd identity with the same
   (provider, sub) → `uq_user_identities_provider_subject` violation → exception → the whole
   transaction rolls back → **returning users could never log in**. `orElse(x)` evaluates `x`
   first; `orElseGet(() -> x)` only when empty.

## Q21. B5 review: the success handler (2026-12-11)
- 5a (Claude): cookie code moved from `LoginController` into `RefreshCookies` (@Component,
  package-private) so password login and social login write the IDENTICAL `rt` cookie (same name,
  path, flags; otherwise logout would miss one). Pure move, guarded by P1-T1 tests: 30/30 green.
- 5b blanks: A `AuthenticationSuccessHandler`, B `getAuthorizedClientRegistrationId()`,
  C `getSubject()`, D `write` — learner correct. E, F filled on request:
  - E `getSession(false)`: `getSession()` = `getSession(true)` creates a session if there is none,
    so "clean up" would CREATE a session just to delete it. `false` only returns an existing one.
  - F `successRedirect()`: the B3 record field.
- Two compile fixes: missing `import static ...RefreshCookies.userAgent;` (the helper is a static
  method of another class, so it needs a static import), and a dangling `security.socialLogin().`.
- `public class` → package-private `class`: only Spring (and SecurityConfig via the
  `AuthenticationSuccessHandler` interface) needs it; `internal.api` stays private to the module.

## Q22. `SocialLoginSuccessHandler` explained line by line (2026-12-11)
File: `identity/internal/api/SocialLoginSuccessHandler.java`. Helper: `RefreshCookies.java`.

### 1. What a "success handler" is
Spring Security does the whole OAuth2/OIDC dance for us (state check, code swap with PKCE
verifier + client secret, ID-token signature, `iss`, `aud`, `exp`, `nonce`). At the very end it
asks one question: **"login worked, now what?"** The answer is an object that implements
`AuthenticationSuccessHandler`. Spring's default answer is "redirect to `/`", which is useless for
us (no session, no token). So we write our own.

Analogy: Spring = airport security (checks the passport). The handler = the hotel shuttle driver
waiting at the exit: calls the hotel desk (service), hands you the key card (cookie), drives you
to the hotel (redirect).

When exactly is it called? Only on `GET /login/oauth2/code/{google|microsoft}?code=..&state=..`
(the provider's redirect back to us), and only if every check passed. If anything failed, the
**failure** handler runs instead (2c).

### 2. The class header
| Code | Meaning |
| --- | --- |
| `@Component` | Spring creates ONE object of this class at startup and can inject it elsewhere |
| `class ...` (no `public`) | only code in `identity.internal.api` sees the class name; others see it only as `AuthenticationSuccessHandler` |
| `implements AuthenticationSuccessHandler` | promises to have the method `onAuthenticationSuccess(...)`; Spring calls it |
| 3 `private final` fields + constructor | constructor injection, same as every service so far |

The 3 dependencies:
| Field | Type | Used for |
| --- | --- | --- |
| `socialLogin` | `SocialLoginService` (B4) | find-or-create our user + issue refresh token |
| `refreshCookies` | `RefreshCookies` (B5a) | write the `rt` cookie exactly like password login |
| `security` | `SecurityProperties` (B3) | read `socialLogin.successRedirect` from YAML |

### 3. The method signature
```java
public void onAuthenticationSuccess(
    HttpServletRequest request, HttpServletResponse response, Authentication authentication)
    throws IOException
```
| Parameter | What it is |
| --- | --- |
| `request` | the incoming HTTP request (the redirect from Google): IP, headers, session |
| `response` | what we send back: we add a cookie header and a redirect |
| `authentication` | **who logged in**, as Spring verified it |
| `throws IOException` | `sendRedirect` writes to the network and may fail; we let Spring deal with it |

There is no return value: a handler answers by **writing into `response`**, not by returning.

### 4. Step 1: unpack what Spring verified
```java
OAuth2AuthenticationToken token = (OAuth2AuthenticationToken) authentication;
OidcUser person = (OidcUser) token.getPrincipal();
Provider provider = Provider.valueOf(token.getAuthorizedClientRegistrationId().toUpperCase(Locale.ROOT));
```
`Authentication` is a general interface (password login, JWT, OAuth2 all use it). For an
`oauth2Login`, Spring always passes the concrete class `OAuth2AuthenticationToken`, so the **cast**
`(OAuth2AuthenticationToken)` is safe: it means "I know which kind it really is, give me its
extra methods".

Russian-doll picture:
```
Authentication                       (general: "someone logged in")
 └─ OAuth2AuthenticationToken        (+ which registration: "google")
     └─ getPrincipal() → OidcUser    (the person: claims of the verified ID token)
```
| Method | Returns | Example |
| --- | --- | --- |
| `token.getAuthorizedClientRegistrationId()` | the YAML key under `registration:` | `"google"` |
| `token.getPrincipal()` | the logged-in person; for OIDC an `OidcUser` (cast needed, declared as `OAuth2User`) | |

`Provider.valueOf("GOOGLE")` turns text into our enum. `valueOf` is exact and case-sensitive,
hence `toUpperCase(...)`. `Locale.ROOT` = "upper-case the plain-English way"; without it, on a
Turkish-language machine `"i".toUpperCase()` becomes `"İ"` and `valueOf` would fail. An unknown id
(e.g. `"github"`) throws `IllegalArgumentException`: fine, we have no such registration.

### 5. Step 2: `OidcUser` methods = ID-token claims
| Method | Claim | Type | Can be null? |
| --- | --- | --- | --- |
| `getSubject()` | `sub` | `String` | never (OIDC requires it) |
| `getEmail()` | `email` | `String` | yes (scope not granted, or no email) |
| `getEmailVerified()` | `email_verified` | `Boolean` (object!) | yes (Microsoft often omits it) |
| `getFullName()` | `name` | `String` | yes |
| also: `getIdToken()`, `getClaims()`, `getIssuer()` | raw token / all claims / `iss` | | |

`Boolean.TRUE.equals(person.getEmailVerified())`:
| `getEmailVerified()` returns | result |
| --- | --- |
| `true` | `true` |
| `false` | `false` |
| `null` (claim missing) | `false` (safe default, ADR-007) |
Writing `if (person.getEmailVerified())` would crash with `NullPointerException` on `null`.

Then we copy these into **our** record `SocialProfile`. Why not pass `OidcUser` to the service?
The service would then depend on Spring Security web classes, and we could not test it without a
browser login (B4's test builds a `SocialProfile` by hand). Rule: **the web layer translates,
the service layer decides.**

### 6. Step 3: our user + our cookie
```java
String rawRefreshToken = socialLogin.login(profile, request.getRemoteAddr(), userAgent(request));
refreshCookies.write(response, rawRefreshToken);
```
- `request.getRemoteAddr()`: the caller's IP, stored on the refresh-token row (audit), like P1-T1.
- `userAgent(request)`: a **static** helper in `RefreshCookies`, reads the `User-Agent` header and
  cuts it to 255 chars (column size). `import static` lets us call it without the class name.
- `refreshCookies.write(...)`: adds `Set-Cookie: rt=...; HttpOnly; SameSite=Strict;
  Path=/api/v1/auth; Max-Age=604800`. Same as password login, because both call the same class.

Note: we do NOT create an access token here. The browser gets only the cookie; the frontend's
`/auth/callback` page then calls `POST /auth/refresh` and receives the access token in JSON,
exactly like after a page reload. One way to get access tokens, not two.

### 7. Step 4: end the short login session (ADR-006)
```java
HttpSession session = request.getSession(false);
if (session != null) { session.invalidate(); }
```
During the login dance Spring kept `state`, `nonce` and the PKCE `code_verifier` in a server
session (cookie `JSESSIONID`). Now that login is finished, that data is useless and the session
is only a liability (memory, a cookie that could be stolen). `invalidate()` deletes it.
| Call | If no session exists |
| --- | --- |
| `getSession()` = `getSession(true)` | **creates** one (wrong here) |
| `getSession(false)` | returns `null` |

### 8. Step 5: redirect to the frontend
```java
response.sendRedirect(security.socialLogin().successRedirect());
```
`sendRedirect` = HTTP **302** + header `Location: http://localhost:5173/auth/callback`. The browser
follows it. No token and no code in that URL: URLs end up in browser history, server logs and
`Referer` headers (Q1), cookies do not.

### 9. `RefreshCookies` (helper, written by Claude in B5a)
| Member | What it does |
| --- | --- |
| `write(response, raw)` | adds the `rt` cookie with a fresh token, Max-Age = refresh TTL (7 days) |
| `clear(response)` | adds the `rt` cookie with empty value and Max-Age 0 = browser deletes it (logout) |
| `name()` | the cookie name from YAML (`rt`), used by `/refresh` and `/logout` to read it |
| `static userAgent(request)` | `User-Agent` header, cut to 255 chars |
| `COOKIE_PATH` | `/api/v1/auth`: the browser sends `rt` only to auth endpoints |
Why `addHeader` and not `setHeader`: other cookies (e.g. `XSRF-TOKEN`) may be in the same
response; `set` would replace them (the P1-T1 bug, Q23 there).

### 10. The whole thing in 6 lines
1. Spring verified Google's answer and calls us with an `OAuth2AuthenticationToken`.
2. We read which provider (`"google"`) and who (`sub`, email, verified, name).
3. We translate that into our own `SocialProfile`.
4. The service finds or creates our user and returns a new refresh token.
5. We put the token in the `rt` cookie and delete the short login session.
6. We redirect to the frontend, which calls `/auth/refresh` to get the access token.

### Interview one-liner
"After Spring Security validates the OIDC response, a custom `AuthenticationSuccessHandler` maps the
`OidcUser` to a provider-neutral profile, finds or creates the local user keyed on (provider, sub),
issues our own refresh token in an HttpOnly cookie, invalidates the login session and redirects to
the SPA with no token in the URL."

## Q23. B6 review: the second filter chain (2026-12-11)
Learner filled B `securityMatcher`, C `IF_REQUIRED`, D `successHandler` correctly. Fixed by Claude:
| Problem | Why it matters |
| --- | --- |
| A was `@Order(2)` (same as the API chain) | Two chains with the same order = undefined which is checked first. The API chain matches EVERYTHING, so if it wins, `/oauth2/**` gets a 401 and social login never starts. Social chain must be `1`. |
| `.authorizeHttpRequests(...)` and `.oauth2Login(...)` were INSIDE the `sessionManagement(session -> ...)` lambda (bracket closed too late) | They are methods of `HttpSecurity`, not of the session configurer: compile error. Each `.xxx(lambda)` must close its own `)` before the next `.yyy(...)`. |
| `.successHandler(SocialLoginSuccessHandler)` (class name) | A method needs an object, not a class name. Use the injected parameter `socialLoginSuccessHandler`. `config` cannot even see that class (package-private): that's the point of injecting by interface. |
| param `sociSuccessHandler` (typo) | renamed to match its use |
| E `security.socialLogin().();` + missing `;` | `failureRedirect()`; a `;` inside an argument list is a syntax error; the statement needs one at the end |

Result: SocialLoginIntegrationTest 5/5 green (was 5/5 red); full `./mvnw verify`: 84 tests, 0
failures, ModuleBoundaryTest green, BUILD SUCCESS. Part 2a is done.

## Q24. Two filter chains explained: methods, when each runs, are both used? (2026-12-11)
File: `config/SecurityConfig.java`. Flow picture: flow map §6d.

### 1. What a "filter chain" is (recap)
Every HTTP request passes a row of security filters BEFORE it reaches a controller (flow map §2).
A `SecurityFilterChain` bean = one such row + a rule for which requests it handles. Until B6 we
had one row for everything. Now we have two rows with different rules.

### 2. The key rule: ONE chain per request, picked by order
Spring (its `FilterChainProxy`) does this for **every** request:
```
for each chain, in @Order (1, 2, ...):
    if chain's securityMatcher matches the URL → use THIS chain only, stop looking
```
- Only one chain runs for a given request. Never both, never half of each.
- The API chain has NO `securityMatcher` = it matches everything. That is why it must be last
  (`@Order(2)`): it is the "everyone else" door.
- Same order on both (our first A bug) = which one is tried first is not defined; if the API chain
  wins, `/oauth2/authorization/google` gets 401 and login never starts.

### 3. "Will both be used in one flow?" YES, but on DIFFERENT requests
One person logging in with Google sends several requests; each one picks its own chain:
| # | Request | Chain | Why |
| --- | --- | --- | --- |
| 1 | `GET /oauth2/authorization/google` | social (1) | matches `/oauth2/**` |
| 2 | (browser is at Google, not at us) | none | |
| 3 | `GET /login/oauth2/code/google?code&state` | social (1) | matches `/login/oauth2/**` → our success handler → 302 to SPA |
| 4 | `POST /api/v1/auth/refresh` (rt cookie) | API (2) | no match in chain 1 → falls to chain 2 (CSRF + Origin) |
| 5 | `GET /api/v1/users/me` (Bearer) | API (2) | JWT check |
So in one login journey: chain 1 for the redirect dance, chain 2 for everything after. A password
login (`POST /api/v1/auth/login`) only ever uses chain 2.

Analogy: two doors in one building. Door 1 "login visitors" hands out a temporary visitor badge
(session) and collects it on the way out. Door 2 "everyone else" checks staff ID cards (JWT).
Each time you walk in you use exactly one door; during one visit you may use both, one after the
other.

### 4. Every method of the new chain
```java
@Bean @Order(1)
SecurityFilterChain socialLoginChain(HttpSecurity http, SecurityProperties security,
                                     AuthenticationSuccessHandler socialLoginSuccessHandler)
```
| Code | What it does | Why we need it |
| --- | --- | --- |
| `@Bean` | Spring builds this chain at startup and registers it | without it the method is just never called |
| `@Order(1)` | position in the "which chain first" list; lower = earlier | must beat the catch-all API chain |
| `HttpSecurity http` | a builder Spring gives us; we configure it, then `http.build()` | one fresh builder per chain |
| `AuthenticationSuccessHandler socialLoginSuccessHandler` | Spring injects our B5 `@Component` by its interface | `config` cannot see the class (package-private), only the interface |
| `.securityMatcher("/oauth2/**", "/login/oauth2/**")` | "this chain handles ONLY these URLs" (`**` = anything below) | turns the chain into "door 1"; the API chain has none = "door 2" |
| `.sessionManagement(s -> s.sessionCreationPolicy(IF_REQUIRED))` | create a server session only when some filter needs to store something | Spring must remember state, nonce, PKCE verifier between request 1 and 3 |
| `.authorizeHttpRequests(a -> a.anyRequest().permitAll())` | nobody needs to be logged in to reach these URLs | they ARE the way to log in; requiring login here would be a loop |
| `.oauth2Login(o -> ...)` | switches on Spring's whole OAuth2/OIDC client login (adds 2 filters, below) | this is the Google/Microsoft login itself |
| `.successHandler(socialLoginSuccessHandler)` | "when login works, call THIS" | default would redirect to `/`; we need user + `rt` cookie + SPA redirect |
| `.failureHandler(new SimpleUrlAuthenticationFailureHandler(url))` | "when any check fails, redirect to THIS url" | default `/login?error` would hit the API chain → bare 401; ours sends the user to the SPA error page |
| `security.socialLogin().failureRedirect()` | the URL from YAML (`http://localhost:5173/login?error=social`) | config, not hard-coded |
| `return http.build()` | turns the builder into the finished chain | |

### 5. What `oauth2Login` adds behind the scenes (2 filters)
| Filter | Listens on | Does |
| --- | --- | --- |
| `OAuth2AuthorizationRequestRedirectFilter` | `GET /oauth2/authorization/{registrationId}` | makes state, nonce, PKCE verifier + challenge; stores them in the session; 302 to the provider's authorize URL |
| `OAuth2LoginAuthenticationFilter` | `GET /login/oauth2/code/{registrationId}` | checks state against the session; swaps code (+ verifier + client secret) for tokens; verifies the ID token (signature via JWKS, `iss`, `aud`, `exp`, `nonce`); builds the `OidcUser`; then calls success OR failure handler |
`{registrationId}` = the YAML key (`google`, `microsoft`), so new providers need only YAML + enum.
These URLs are Spring defaults; that is why our matcher lists exactly these two paths.

### 6. `SessionCreationPolicy` values
| Value | Meaning | Where |
| --- | --- | --- |
| `ALWAYS` | create a session on every request | never here (waste, bigger attack surface) |
| `IF_REQUIRED` | create one only when a filter must store something (Spring's default) | social chain: storing state/nonce/verifier |
| `NEVER` | never create, but use one if it already exists | not used |
| `STATELESS` | never create AND never use one; every request proves itself (JWT) | API chain |
The session lives only from request 1 to request 3 (about a minute); the success handler
`invalidate()`s it (ADR-006). Its cookie `JSESSIONID` is HttpOnly + SameSite=**Lax**: Lax because
request 3 is a top-level redirect FROM Google, and `Strict` would not send the cookie then, so
Spring could not find the state and login would fail.

### 7. Why the social chain has NO csrf/JWT/Origin settings
- **JWT (`oauth2ResourceServer`)**: nobody has a token yet; this chain is how you get one.
- **CSRF token**: both URLs are `GET`; CSRF protection only guards state-changing methods. The
  login-CSRF attack (attacker logs you into THEIR account) is blocked by the `state` check instead.
- **Origin check**: request 3 comes from Google's redirect, so the Origin would be Google's or
  missing; our filter would wrongly block it. It stays on the API chain for refresh/logout only.

### 8. The existing API chain: what changed
Only `@Order(2)` was added. Everything else (CSRF on refresh/logout, `STATELESS`, JWT, Origin
filter) is exactly as in P1-T1. Proof: all P1-T1 tests still green in the 84-test `verify`.

### Interview one-liner
"I use two `SecurityFilterChain` beans: an `@Order(1)` chain scoped with `securityMatcher` to the
OAuth2 endpoints, with `IF_REQUIRED` sessions because the authorization-code flow must keep state,
nonce and the PKCE verifier between redirects, and a catch-all stateless JWT chain for the API.
`FilterChainProxy` picks the first matching chain per request, so a login journey uses the first
chain for the redirect dance and the second for everything after."

## Q25. 2b linking rules: what changed and why (2026-12-11)
Learner first found the Optional-chain skeleton hard to follow; re-explained as plain if/else.
**The one-sentence change:** before creating a user, look for an existing user with the same
**verified** email; if found, attach the new identity to that user (link) instead of creating.

```
BEFORE (B4)                         AFTER (2b)
1. create a new user                1. email verified AND a user has it?
2. save identity for it                  yes → use that user (LINK)
                                         no  → create a new user (name cleaned up)
                                    2. save identity for it (unchanged)
```
| Method | Job |
| --- | --- |
| `linkOrCreateUser` | step 1 (if/else: link or create) + step 2 (identity row) |
| `existingUserWithVerifiedEmail` | `Optional.empty()` if unverified or no email (never link); else `findByEmailIgnoreCase` |
| `displayNameFrom` | `null`/blank → `"User"`; else `strip()` and cut to 100 (varchar(100)) |

Why each rule:
- **Link only on verified:** else the takeover attack (ADR-007): attacker's provider account claims
  the victim's email without proof → would log in as the victim. Guard test:
  `should_createSeparateUserWithoutEmail_when_unverifiedEmailMatchesExistingUser`.
- **Link = add an identity row, change nothing in `users`:** the person's own name and password
  stay; password login keeps working. One user, many identities (test: Google + Microsoft → 1 user,
  2 identity rows).
- **Case-insensitive:** `LEE@Example.com` from the provider = `lee@example.com` registered locally.
- **Display name:** the DB said `NOT NULL` and `varchar(100)`; providers may send no name or a very
  long one. Clean input at the boundary instead of a 500.
- `Optional`: a box that holds a value or is empty; `isPresent()` = anything inside?, `get()` = take
  it out. Same logic as B4's `.orElseGet(...)`, just written out.

Red → green: 4 red (2 × `duplicate key uq_users_email`, NOT NULL display_name, varchar(100)
overflow), 2 guard tests green before and after. After: `SocialAccountLinkingIntegrationTest` 6/6,
`SocialLoginIntegrationTest` 5/5, `SocialLoginServiceIntegrationTest` 3/3 = 14/14.
Known gap (2c/later): two FIRST logins with the same new verified email at the same instant can
both miss the lookup; the unique constraint stops the second (error, never a wrong link).

## Q26. 2c part 1: every failure ends the same clean way (2026-12-11)
Rule: any failure → 302 to SPA `/login?error=social`, no `rt` cookie, nothing half-written in the
DB, login session invalidated (ADR-006).

| Failure | Who detects it | Before 2c | After |
| --- | --- | --- | --- |
| tampered `state` (login CSRF) | Spring (`OAuth2LoginAuthenticationFilter`) | ✅ error page | ✅ |
| replayed callback (history) | Spring: session gone / code one-time | ✅ | ✅ |
| person clicks Cancel (`?error=access_denied`) | Spring | ✅ | ✅ |
| genuine callback AFTER a failed try | — | ❌ logged in (default `SimpleUrlAuthenticationFailureHandler` keeps the session + stored state; it even saves the exception IN the session) | ✅ refused: our handler invalidates |
| verified email of a LOCKED user | our service | ❌ linked + tokens | ✅ refused, link rolled back |
| returning social user now LOCKED | our service | ❌ tokens | ✅ refused |

Pieces:
- `SocialLoginService.login`: `if (user.getStatus() != UserStatus.ACTIVE) throw new
  InvalidCredentialsException();` after find/link/create, before issuing the token. The block must
  be enforced on EVERY login path (password had it since P1-T1; Google was a side door).
- Rollback: `login` is `@Transactional`; a `RuntimeException` undoes the identity row the link just
  saved. Test checks 0 identity rows and 0 refresh tokens for the locked user.
- `SocialLoginFailureHandler` (`AuthenticationFailureHandler`): `onAuthenticationFailure` (Spring's
  checks) and `fail(...)` (our check) both → `getSession(false)` → `invalidate()` → redirect.
- `SocialLoginSuccessHandler`: `try { login } catch (InvalidCredentialsException) { fail; return; }`.
  An exception escaping a success handler would be a 500 page.
- `SecurityConfig`: `.failureHandler(socialLoginFailureHandler)` injected by interface (class is
  package-private); `SecurityProperties` param no longer needed in that chain.
Proof: SocialLoginFailure 6/6, SocialLogin 5/5, SocialAccountLinking 6/6 = 17/17.
Learner first forgot change 4 (SecurityConfig): 2 of 3 pieces of a fix are not a fix; the
`requireNewLogin` test exists exactly to catch that.

## Q27. 2c part 2: Microsoft's issuer check (2026-12-11)
**Problem:** Spring checks `iss` == the yml `issuer-uri` exactly. Google has one issuer for everyone.
Microsoft "common" serves every organisation (tenant), and each signs with its own issuer
`https://login.microsoftonline.com/{tenant-id}/v2.0`. So real-oidc has no `issuer-uri` for
Microsoft, and with none, Spring's `OidcIdTokenValidator` SKIPS the issuer check: any `iss` passed.

**Fix:** check the SHAPE + consistency instead of one value:
1. `iss` matches `^https://login\.microsoftonline\.com/([0-9a-fA-F-]{36})/v2\.0$` (whole text,
   v2 only, Microsoft host only);
2. the tenant id captured from `iss` equals the token's `tid` claim.
Analogy: branch-printed ID badges: check the official format and that the branch number on the
badge matches the holder's record.

| Piece | Job |
| --- | --- |
| `MicrosoftIssuerValidator implements OAuth2TokenValidator<Jwt>` | the 2 rules; `success()` or `failure(new OAuth2Error("invalid_id_token", ...))` |
| `IdTokenValidationConfig.idTokenDecoderFactory()` (`@Bean JwtDecoderFactory<ClientRegistration>`) | Spring's `oauth2Login` uses this bean (documented) to decode + check every ID token |
| `idTokenValidator(registration)` | Spring's checks (`JwtTimestampValidator` + `OidcIdTokenValidator`) + ours ONLY for `microsoft` with no `issuer-uri` |
| `DelegatingOAuth2TokenValidator` | runs all validators; passes only if EVERY one passes (inspectors in a row; no one overrules a "no") |

Regex pieces: `^`/`$` whole text; `\\.` a literal dot (bare `.` = any char); `( )` group 1 =
the tenant id; `{36}` exactly 36 chars (a GUID); `matches()` = whole text, `find()` = anywhere.
Why `tid` too, not only the shape: the shape alone accepts ANY tenant's issuer string; matching
`tid` makes the token internally consistent (issuer and tenant claim agree).
Why only without a fixed issuer: tests' mock plays Microsoft WITH `issuer-uri`, where Spring's exact
check already applies; Google always has its fixed issuer.
Tests (10, pure unit): valid; tenant ≠ tid; evil host; v1 issuer `sts.windows.net`; extra text;
missing tid; error code; wiring for microsoft-without-issuer; Google exact check kept; audience
still checked (ours is ADDED, not a replacement).
Build note: full `verify` failed once on Checkstyle `MagicNumber` ('100' in `displayNameFrom`, from
Claude's simplified 2b skeleton). Fixed with `FALLBACK_DISPLAY_NAME`, `MAX_DISPLAY_NAME`. Lesson:
run `./mvnw verify` (not only `test`) before calling a part done: it also runs Checkstyle,
Spotless check, JaCoCo, ArchUnit. Result: 106 tests, BUILD SUCCESS.

## Q28. 2d break-it: drill results (2026-12-11)
Setup: app via `java -jar ... --spring.profiles.active=local` (mock-oidc), Compose `core`.
Drills 1-2 run by the learner in the browser; drills 3-4 run by Claude with curl against the
learner's running app, on the learner's request ("you complete the drill and write the results").

### Drill 1: provider down
| Case | Prediction | Result | Why |
| --- | --- | --- | --- |
| 1a mock stopped, app running, start login | "app fails" | browser: *can't connect to localhost:8082*; **our app answered normally (302)** | building the authorize URL needs no provider call (addresses loaded at startup); the BROWSER talks to the provider |
| 1c mock stopped, restart app | "app fails" ✅ | `Application run failed` ← `clientRegistrationRepository` ← `Unable to resolve Configuration with the provided Issuer of "http://localhost:8082/google"` ← `ConnectException: Connection refused` on `/.well-known/openid-configuration` | `issuer-uri` = discovery AT STARTUP = startup dependency on the provider (fail fast) |
Reading a Spring startup error: **bottom `Caused by` = root cause**, the rest are consequences.
Our app calls the provider only (1) at startup (discovery, only with `issuer-uri`) and (2) at the
callback (token swap + JWKS). (2) failing → auth exception → our failure handler → error page.
Prod (`real-oidc`): Google built-in addresses + Microsoft spelled out → **no startup call**, so a
provider outage degrades only social login, never app startup. Side lesson: `docker compose start`
only wakes STOPPED containers; after they were removed, `up -d` recreates them. `java -jar <file>
--spring...`: JVM options before the file, app arguments after it.

### Drill 2: tampered `state` (login CSRF)
Result: `http://localhost:5173/login?error=social`, nobody logged in. The mock echoed
`state=attacker` back unchanged: **providers do not check state; the client must**. Spring found no
stored authorization request for that state (`authorization_request_not_found`) → our failure
handler (session invalidated) → error page. Blocks login CSRF (victim silently logged into the
attacker's account).

### Drill 3: wrong `redirect_uri` (stealing the code)
The mock accepts ANY redirect_uri, so the code was delivered to `http://localhost:9999/steal`.
(Real Google/Microsoft: exact-match list of registered URIs → `redirect_uri_mismatch`: defence 1.)
| Variant | Result | Stopped by |
| --- | --- | --- |
| 5a stolen code used in the ATTACKER's browser (no session) | `/login?error=social` | **state**: no matching login in that session (defence 2) |
| 5b stolen code used in the SAME browser that started the login | `/login?error=social` | provider token endpoint: our app swaps with ITS redirect_uri → `invalid_grant: redirect_uri does not match the authorization request` (defence 3) |
| control: same flow, redirect_uri untouched | `/auth/callback` | (login works) |
Direct probe of the token endpoint with a stolen code:
| Swap with | Result |
| --- | --- |
| our redirect_uri + right verifier | `invalid_grant: redirect_uri does not match` |
| attacker's redirect_uri + right verifier | tokens (only possible if the attacker ALSO had the verifier) |
| attacker's redirect_uri, no verifier | `invalid_grant: invalid_pkce: code_verifier is required` (defence 4: PKCE) |
+ the client secret (defence 5) never leaves our server. A stolen code alone is worthless.
Interview: "Defence in depth: registered redirect URIs, state, redirect_uri binding at the token
endpoint, PKCE and the client secret each stop code theft on their own."

### Drill 4: account takeover by an unverified email
| Step | Result |
| --- | --- |
| 4a register `victim@drill.test` with a password | `201` |
| 4b Eve logs in via Google claiming `victim@drill.test`, `email_verified: false` | logged in (`/auth/callback`) **as a separate user** |
| 4c DB | `Victim` (email set, password, NO identity) and `Eve` (**email NULL**, no password, GOOGLE `eve-attacker`, idp_email `victim@drill.test`, verified `f`) |
| 4d real victim logs in via Google, same email, `email_verified: true` | **linked** to `Victim`: GOOGLE `real-victim`, verified `t`; still 2 users |
| victim's password login afterwards | `200` |
Eve got an empty account of her own, never the victim's. The victim's account gained a Google
identity only through a PROVEN email, kept its password, and Eve's row does not "take" the
address (NULL), so the victim could still register/reset by email. This is ADR-007 working.

## Q29. P1-T2 quiz: model answers (2026-12-11)
The learner asked Claude to answer the quiz. The 5 questions fold in the 10 open check questions
(B5, B6, 2b, 2c-1, 2c-2). All 5 go to `docs/review-queue.md`: re-answer them from memory later.

### 1. Why `/auth/callback` with no token in the URL, and how does the SPA get its access token?
- URLs leak: browser history, server/proxy access logs, the `Referer` header sent to other sites,
  analytics scripts, screenshots. A token there is a token handed out. (Same for the provider's
  `code`: that's why it is one-time, short-lived and useless without verifier + secret.)
- The success handler puts only the **HttpOnly `rt` cookie** on the 302 (JavaScript can't read
  it). The SPA's `/auth/callback` page then calls `POST /api/v1/auth/refresh` (with CSRF header +
  Origin) and receives the access token in the **JSON body**, exactly as after a page reload. One
  way to get access tokens for both login types.
- B5 Q2, if `getEmailVerified()` is `null`: `Boolean.TRUE.equals(null)` = `false` → treated as
  NOT verified → `users.email` = **NULL** (the email is kept only on the identity row with
  `email_verified = false`), and no link happens. A plain `if (getEmailVerified())` would throw a
  `NullPointerException`.

### 2. Why two filter chains? What if the API chain is checked first? IF_REQUIRED vs STATELESS?
- The login dance and the API need opposite things: the dance must remember state, nonce and the
  PKCE verifier between two browser requests (a server session); the API must be stateless (every
  request proves itself with a Bearer JWT, scales without shared sessions).
- `FilterChainProxy` picks the FIRST chain in `@Order` whose `securityMatcher` matches, and only
  that chain runs. The API chain has no matcher = matches everything. If it came first,
  `GET /oauth2/authorization/google` would hit the JWT check → 401, and social login could never
  start (the social chain would never be reached).
- `IF_REQUIRED`: create a session only when a filter needs to store something (the authorization
  request); it lives ~1 minute and is invalidated by our success/failure handlers (ADR-006).
  `STATELESS`: never create or use a session; with sessions on the API, a cookie would
  authenticate API calls and we'd need CSRF everywhere.

### 3. Local `ana@x.com`; Microsoft sends `ana@x.com`, `email_verified: false`. What happens? Why does a link add a row?
- No link. `existingUserWithVerifiedEmail` returns empty for an unverified email, so a NEW user is
  created with `email = NULL` (no password), plus a MICROSOFT identity row that keeps
  `ana@x.com` with `email_verified = false`. The local Ana is untouched.
- Why right: anyone can create a provider account with someone else's address without proving
  it. Linking on it = **account takeover** (the attacker would log in as Ana with their own
  Microsoft password). Storing NULL (not the unverified address) on the user keeps `ana@x.com`
  free, so the real Ana can still register or reset by email (UNIQUE allows many NULLs). Drill 4
  showed exactly this.
- A link only INSERTs a `user_identities` row: the user is the person, identities are ways in.
  Changing `users` would overwrite the person's own data (name, email, password: proven by
  `should_linkToExistingUser...`) and could not represent several providers on one account
  (Google + Microsoft + password = 1 user, 2 identity rows).

### 4. Why is the blocked-user check in `SocialLoginService`? Why is no identity row left?
- A block must hold on EVERY way in. `LoginService` checked status for password logins since
  P1-T1, but Google/Microsoft logins never pass through it: without the check in the social
  service, a LOCKED user simply clicks "Login with Google" (side door). The check sits after
  find/link/create and before issuing the refresh token.
- `login` is `@Transactional`. If the user was just linked, the identity row is already saved in
  this transaction. `InvalidCredentialsException` is a `RuntimeException` → Spring rolls back the
  whole transaction → the identity row (and any token) disappears. The success handler catches the
  exception and calls `failureHandler.fail(...)` (invalidate session, redirect to the error page)
  instead of letting it become a 500. Test: 0 identity rows, 0 refresh tokens for the locked user.

### 5. Why can't we check Microsoft's issuer exactly, and what do we check instead?
- Microsoft's `common` endpoint serves every organisation (tenant), and each tenant signs ID
  tokens with ITS OWN issuer `https://login.microsoftonline.com/{tenant-id}/v2.0`. There is no
  single value to compare, so the yml has no `issuer-uri`, and then Spring's
  `OidcIdTokenValidator` skips the issuer check entirely.
- `MicrosoftIssuerValidator` (added to Spring's checks via `DelegatingOAuth2TokenValidator`, only
  for `microsoft` without `issuer-uri`): (1) `iss` must match
  `^https://login\.microsoftonline\.com/{36-char GUID}/v2\.0$` (whole text, Microsoft host, v2);
  (2) the tenant id inside `iss` must equal the token's `tid` claim. Why `tid` too: the shape
  alone accepts any tenant's issuer string; matching `tid` makes the token internally consistent.
  Signature (Microsoft's JWKS), `aud` = our client id and `exp` are still checked by Spring.
