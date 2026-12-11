# ADR-006: OAuth2 login state kept in a short-lived session on a separate filter chain

- **Status:** Accepted
- **Date:** 2026-12-10
- **Task:** P1-T2 (Google and Microsoft login)

## Context

Social login uses the OAuth2 authorization code flow with OpenID Connect and PKCE. It is a round
trip through the browser:

```
1. GET /oauth2/authorization/google            our app builds an authorization request:
                                               state, nonce, PKCE code_verifier (secret) and
                                               code_challenge = SHA-256(code_verifier)
2. 302 → accounts.google.com/...?state=S&nonce=N&code_challenge=C&redirect_uri=...
3. the user logs in AT GOOGLE (we never see the password)
4. 302 → /login/oauth2/code/google?code=X&state=S
5. our app must now find the request it made in step 1:
     - state from the URL == state we generated?   (else: a forged login, CSRF)
     - send code X + code_verifier to Google        (PKCE: proves we started the flow)
     - ID token nonce == nonce we generated?        (else: a replayed ID token)
```

Between step 1 and step 5 (a few seconds, up to a few minutes) the server must **remember** the
authorization request: `state`, `nonce` and the secret `code_verifier`. Spring Security keeps it in
an `AuthorizationRequestRepository`; the default implementation stores it in the **HTTP session**.

Our API is **stateless** (ADR-005): `SessionCreationPolicy.STATELESS`, no session anywhere. So we
must decide where this short-lived login state lives.

## Decision

Keep the default session-based repository, but **only for the login dance**, on a **separate
security filter chain**:

- **Chain 1 (new, `@Order(1)`)** matches only `/oauth2/**` and `/login/oauth2/**`. It runs
  `oauth2Login()` and allows a session (`SessionCreationPolicy.IF_REQUIRED`). The session holds
  the authorization request for the seconds between step 1 and step 5 and is **invalidated** by our
  success handler (and failure handler) as soon as our own refresh cookie is set.
- **Chain 2 (the existing one)** matches everything else and stays `STATELESS`, Bearer + cookie
  endpoints exactly as in P1-T1.
- The session cookie (`JSESSIONID`) is `HttpOnly`, `Secure` outside local, and **`SameSite=Lax`**,
  not `Strict`: step 4 is a top-level redirect *from Google's site*, and a `Strict` cookie would not
  be sent on it, so the login could never finish. `Lax` cookies are sent on top-level GET
  navigations, which is exactly this case, and still not on cross-site POSTs or embedded requests.

## Alternatives considered

| Option | Why not (now) |
| --- | --- |
| **Encrypted cookie** holding the authorization request (custom `AuthorizationRequestRepository`) | Fully stateless and works on any instance, but it is custom security code: we would have to encrypt (the `code_verifier` is a secret), sign, expire and size-limit the cookie ourselves, and test all of it. More risk than value while we run one instance. |
| Session for the **whole** API | Gives up statelessness everywhere for something needed for seconds; brings back CSRF and session-fixation concerns for every endpoint. |
| Skip PKCE / `state` / `nonce` | Each one closes a real attack (code interception, login CSRF, ID-token replay). Not an option. |

## Consequences

- Spring does the protocol work (state check, PKCE, ID-token signature + `iss` / `aud` / `exp` /
  `nonce` validation); we write only the success and failure handlers and the account rules
  (ADR-007).
- The session exists for seconds per login and is invalidated right after; the API itself stays
  stateless.
- **Several app instances (Phase 4):** steps 1 and 5 may hit different instances, which would not
  share an in-memory session. Then either the gateway uses sticky routing for `/oauth2/**` and
  `/login/oauth2/**`, or we add Spring Session with Redis (Redis is already in the stack), or we
  switch to the encrypted-cookie repository. Revisit this ADR in P4.
- Two filter chains means the order matters: the OAuth2 chain must be checked first and match only
  its paths, or it would swallow API requests.
