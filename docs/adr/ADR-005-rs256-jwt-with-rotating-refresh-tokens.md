# ADR-005: RS256 access tokens with rotating refresh tokens

- **Status:** Accepted
- **Date:** 2026-12-07
- **Task:** P1-T1 (access token built in 1b, refresh rotation in 1c)

## Context

The API must stay stateless (no server session) and fast, yet let users stay logged in for days
and let us cut off a stolen session. A JWT can't be revoked before it expires, and one long-lived
token that never changes gives an attacker who copies it (info-stealer malware, a leaked log)
silent access for its whole lifetime. A second question the SPEC leaves open: what happens when
two requests refresh with the same token at the same moment (two browser tabs)?

## Decision

- **Access token:** JWT signed with RS256, 15 minutes, claims `sub`, `roles`, `iss`, `aud`,
  `exp`, `jti`. Verified on every request with the public key, without a database lookup. The
  public key is published at `/.well-known/jwks.json` with a `kid`. Prod keys come from
  environment variables; other profiles generate a key pair in memory at startup.
- **Refresh token:** a random 256-bit opaque value, 7 days, sent only as an HttpOnly cookie
  (`SameSite=Strict`, path `/api/v1/auth`, `Secure` outside local). Only `SHA-256(token)` is
  stored, in `refresh_tokens`.
- **Rotation:** every successful refresh marks the old row as replaced and issues a new token in
  the same family (one family per login).
- **Reuse detection:** presenting a replaced or revoked token revokes the whole family.
- **Concurrent refresh, strict option:** the row is locked (`SELECT ... FOR UPDATE`), so exactly
  one request wins. The loser sees an already-replaced token, which is treated as reuse: the
  family is revoked and the user logs in again. The frontend avoids this by sharing one in-flight
  refresh across tabs and requests (SPEC P1-T11).

## Alternatives considered

1. **HS256 (one shared secret).** Rejected: every service that verifies tokens could also forge
   them, and the secret must be copied everywhere.
2. **Server sessions only** (session id cookie, state in the database or Redis). Rejected for the
   API: a lookup on every request and sticky state; it also doesn't teach the token model the
   later distributed phases need.
3. **Long-lived access token, no refresh token.** Rejected: a stolen token works for days and
   can't be revoked.
4. **Grace window for concurrent refresh** (a token replaced less than about 5 seconds ago gets a
   plain 401 without revoking the family). Rejected for now: more code, and a thief replaying
   inside the window is not caught. Can be revisited if the frontend can't avoid parallel
   refreshes.

## Consequences

**Good**
- Stateless, fast checks for every normal request; one database hit per 15 minutes per user.
- A stolen refresh token is detected the first time both parties use it, and the session dies.
- A leaked `refresh_tokens` table holds only hashes.

**Bad**
- A stolen access token still works for up to 15 minutes (accepted; short TTL is the mitigation).
- Two tabs refreshing at once log the user out; the frontend must share one refresh call.
- Cookie-based refresh needs CSRF protection (double-submit token and Origin check, step 1d).
