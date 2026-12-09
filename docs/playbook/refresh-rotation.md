# Refresh Tokens with Rotation and Reuse Detection

## 1. What and Why

- The access token (JWT) lives 15 minutes and is never stored server-side, so it can't be revoked
  early. Short life limits the damage of a stolen one.
- To avoid logging in every 15 minutes, login also issues a **refresh token**: a random 256-bit
  opaque value (no claims, not a JWT), valid 7 days, used only at `POST /api/v1/auth/refresh` to
  get a new access token.
- Stored as `SHA-256(token)` only: a leaked table gives nothing usable. SHA-256 (fast) is fine
  because the token is random; bcrypt (slow) is only needed for guessable passwords.
- Sent as an HttpOnly cookie (`SameSite=Strict`, path `/api/v1/auth`, `Secure` outside local):
  JavaScript can't read it, so XSS can't steal it, and the browser sends it only to auth paths.
- **Rotation:** every refresh marks the old token as used (`replaced_by`) and issues a new one in
  the same **family** (all tokens descending from one login).
- **Reuse detection:** a used or revoked token presented again means a copy exists. The server
  can't tell the thief from the user (the thief may hold the newest token), so it revokes the
  **whole family**; both must log in again.
- Prevents: stolen long-lived session cookies (info-stealer malware) giving silent access for
  weeks.

## 2. Minimal How

Files (paths under `apps/ticketing-app/src/main/`):

| File | Role |
| --- | --- |
| `resources/db/migration/V3__refresh_tokens.sql` | table; `UNIQUE (token_hash)` (lookup), index on `family_id` (revoke) |
| `identity/internal/domain/RefreshToken` | entity: `issue(...)`, `isUnused()`, `isExpired(clock)`, `markReplacedBy(id)` |
| `identity/internal/infra/RefreshTokenRepository` | `@Lock(PESSIMISTIC_WRITE) findByTokenHash`, bulk `revokeFamily` |
| `identity/internal/application/RefreshTokenService` | random token, SHA-256, `issueForNewLogin`, `rotate` |
| `identity/internal/application/LoginService` | `login` returns access + refresh; `refresh` (NOT transactional) |
| `identity/internal/api/LoginController` | sets the cookie (`ResponseCookie`); `POST /refresh` reads it (`WebUtils.getCookie`) |
| `config/SecurityProperties` + `application.yml` | `refresh-token-ttl: 7d`, `refresh-cookie: {name, same-site, secure}`; prod `secure: true` |
| `config/SecurityConfig` | `POST /api/v1/auth/refresh` is `permitAll` (the cookie is the proof) |

The core, with the line that matters most:
```java
@Transactional(noRollbackFor = InvalidRefreshTokenException.class)   // keep the revocation!
public Rotation rotate(String rawToken, String ip, String userAgent) {
  RefreshToken current = tokens.findByTokenHash(sha256Hex(rawToken))  // SELECT ... FOR UPDATE
      .orElseThrow(InvalidRefreshTokenException::new);
  if (!current.isUnused()) {                                          // reuse → kill the family
    tokens.revokeFamily(current.getFamilyId(), Instant.now(clock));
    throw new InvalidRefreshTokenException();
  }
  if (current.isExpired(clock)) throw new InvalidRefreshTokenException();
  String newRaw = newRawToken();                                      // 32 bytes SecureRandom → Base64url
  RefreshToken next = RefreshToken.issue(current.getUserId(), current.getFamilyId(), sha256Hex(newRaw), ...);
  tokens.save(next);
  current.markReplacedBy(next.getId());                               // dirty checking, no save()
  return new Rotation(current.getUserId(), newRaw);
}
```
Cookie: `rt=<43 chars>; Path=/api/v1/auth; Max-Age=604800; HttpOnly; SameSite=Strict` (+ `Secure`
in prod).

## 3. How It Breaks

| # | Failure | What you'd see |
| --- | --- | --- |
| 1 | Revocation written, then an exception inside `@Transactional` → **rollback undoes the revoke** | replay → 401, but the family's newest token still → 200 (seen, drill 1) |
| 2 | Caller of `rotate` is also `@Transactional` → joined tx, outer proxy rolls back | same as 1, even with `noRollbackFor` on `rotate` |
| 3 | No row lock: two refreshes of one token both read "unused" | two 200s, two live successors, reuse never detected |
| 4 | `REQUIRES_NEW` for the revoke while `rotate` holds the row lock | deadlock / hang: the new tx waits for a lock its own caller holds |
| 5 | Raw token stored instead of the hash | a DB dump or SQL injection gives working sessions |
| 6 | `java.util.Random` instead of `SecureRandom` | tokens predictable from a few samples |
| 7 | Cookie without `HttpOnly` / with `Path=/` | XSS can read it / it's sent with every API call |
| 8 | User agent longer than `varchar(255)` | INSERT fails → 500 on login |
| 9 | `login` left `@Transactional(readOnly = true)` | Postgres: "cannot execute INSERT in a read-only transaction" |

## 4. How To Handle

| # | Guard | Proved by |
| --- | --- | --- |
| 1 | `@Transactional(noRollbackFor = InvalidRefreshTokenException.class)` on `rotate` | `should_revokeWholeFamily_when_rotatedTokenIsReused` |
| 2 | `LoginService.refresh` is deliberately not transactional, so `rotate` is the outermost tx | same test (would go red again) |
| 3 | `@Lock(PESSIMISTIC_WRITE)` on `findByTokenHash` | `should_haveExactlyOneWinner_when_sameTokenIsRefreshedConcurrently` |
| 4 | one transaction; the revoke runs in it, the lock is released at commit | concurrency test finishes, no hang |
| 5 | store `sha256Hex(raw)` only | `should_storeOnlySha256OfRefreshToken_when_loginSucceeds` |
| 6 | `SecureRandom`, 32 bytes | `should_setHttpOnlyStrictRefreshCookie_when_loginSucceeds` (43 chars, Base64url) |
| 7 | `ResponseCookie` with `httpOnly(true)`, `path("/api/v1/auth")`, `sameSite`, `secure` from config | same cookie test |
| 8 | controller cuts the user agent to 255 characters | review (no test yet) |
| 9 | `login` is `@Transactional` | every login test (they'd all fail) |

## 5. How To Check

```bash
./mvnw test "-Dtest=RefreshIntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"   # PowerShell: quote -D args
docker compose exec postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT left(token_hash,10) AS hash, family_id, replaced_by IS NOT NULL AS used, revoked_at IS NOT NULL AS revoked FROM refresh_tokens ORDER BY created_at DESC LIMIT 3;"'
```

### 5a. Evidence (2026-12-07 / 2026-12-08)

- Red first: `RefreshIntegrationTest` written before the code; 9 tests red (no endpoint, no table).
- After D3, before the fix: `Tests run: 9, Failures: 2` (drill 1 below).
- After the fix: `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`.
- Full build: `Tests run: 57, Failures: 0, Errors: 0, Skipped: 0`, `You have 0 Checkstyle violations.`,
  `BUILD SUCCESS`.

### 5b. Break-it drills

1. **The rollback trap** (2026-12-08): `rotate` had plain `@Transactional`. Prediction: the reuse
   is detected (401) but the revocation is rolled back. Actual:
   ```
   should_revokeWholeFamily_when_rotatedTokenIsReused                line 142: expected: 401 but was: 200
   should_haveExactlyOneWinner_when_sameTokenIsRefreshedConcurrently line 177: expected: 401 but was: 200
   ```
   Cause: `InvalidRefreshTokenException` is a RuntimeException, so Spring rolled back the
   transaction, including the `UPDATE` from `revokeFamily`. Fix:
   `@Transactional(noRollbackFor = InvalidRefreshTokenException.class)` → 9/9 green.

2. **Replay a stolen refresh token by hand** (2026-12-08, `local` profile, curl in Git Bash): the
   victim logs in (`-c victim.txt`), the thief copies the cookie file, the victim refreshes, then
   the thief replays the old token. Prediction: 200, 401, 401, and both rows revoked. Actual
   (token values removed):
   ```
   login:  Set-Cookie: rt=<43 chars>; Path=/api/v1/auth; Max-Age=604800; Expires=...; HttpOnly; SameSite=Strict
   victim refresh: 200
   {"detail":"Please log in again.","status":401,"title":"Unauthorized","code":"UNAUTHENTICATED","traceId":"..."}
   thief replay: 401
   victim again: 401

       hash    |              family_id               | used | revoked
   ------------+--------------------------------------+------+---------
    50665c4089 | 843d4412-2639-4782-bb2d-76dde054ec4c | f    | t
    82a901d437 | 843d4412-2639-4782-bb2d-76dde054ec4c | t    | t
   ```
   One family, the first token used, both revoked, only hashes stored. The thief is out, and the
   victim must log in again (the price of not knowing who is who). Cookie files deleted afterwards.

3. **Forged cross-site POSTs against the cookie endpoints** (2026-12-09, 1d, `local` profile, curl).
   Login now sets two cookies:
   ```
   Set-Cookie: XSRF-TOKEN=<uuid>; Path=/
   Set-Cookie: rt=<43 chars>; Path=/api/v1/auth; Max-Age=604800; Expires=...; HttpOnly; SameSite=Strict
   ```
   Then (token values removed):
   ```
   A forged form:      403     cookies only, Origin evil          → OriginCheckFilter
   B wrong origin:     403     correct CSRF pair, Origin evil     → OriginCheckFilter
   C no csrf header:   403     our Origin, no X-XSRF-TOKEN        → CsrfFilter
   D forged logout:    403     logout, Origin evil                → OriginCheckFilter
   E real frontend:    200     our Origin + matching header       → passes both
   ```
   E succeeding with the same `rt` proves A-D were stopped before the controller (the token was
   not used up). Each layer is enough on its own for these cases: B shows the Origin check stops a
   request that has a valid CSRF pair; C shows the CSRF check stops one with a valid Origin.

4. **Set-Cookie overwritten** (2026-12-09, found by `CsrfProtectionIntegrationTest`): login answered
   with only `rt`; the `XSRF-TOKEN` cookie written earlier by Spring Security was gone. Cause: in
   Spring Framework 7 the `ResponseEntity` headers are written through an adapter backed by the
   servlet response, so `.header(SET_COOKIE, ...)` replaced the existing `Set-Cookie`. Fix: add our
   cookie with `HttpServletResponse.addHeader(SET_COOKIE, ...)`. Lesson: when several components set
   cookies, add, never set.

### 5c. Logout and CSRF (1d)

- `POST /api/v1/auth/logout`: `revokeFamilyOf(raw)` (row lock, so `@Transactional`), then
  `Set-Cookie: rt=; Max-Age=0` with the SAME name and path (otherwise the browser keeps the old
  one). Always 204, also without or with an unknown cookie. `LogoutIntegrationTest` 5/5.
- CSRF only where a cookie authenticates: `csrf.spa()` (cookie `XSRF-TOKEN`, not HttpOnly; header
  `X-XSRF-TOKEN`) + `requireCsrfProtectionMatcher(POST /refresh, POST /logout)`. Spring creates the
  token lazily, so login calls `csrfToken.getToken()` to send the cookie.
- `OriginCheckFilter` before `CsrfFilter` on the same two endpoints; allowed origins from
  `ticketing.security.cors-allowed-origins`; a missing Origin → 403 (strict, decided 2026-12-09).
  `CsrfProtectionIntegrationTest` 8/8.

## 6. Trade-offs

| Option | Cost |
| --- | --- |
| **Chosen:** opaque token, hashed, rotation + family revocation (ADR-005) | one DB lookup + write per refresh; a reuse logs the real user out too |
| Strict concurrency (the loser counts as reuse) | two tabs refreshing at the same instant log the user out; rare, and safe |
| Grace window (accept the previous token for ~N seconds) | friendlier for tabs, but a thief racing within the window wins; more code |
| JWT as refresh token | no DB lookup, but can't be revoked or rotated with reuse detection |
| Long-lived access token, no refresh | simplest, but a stolen token works for days and can't be revoked |
| Refresh token in `localStorage` + body | works for mobile; readable by any XSS on web (mobile path is Phase 9) |

At larger scale: delete expired rows with a scheduled job, keep refresh on the primary DB (it
needs the lock), alert on reuse events (they mean a stolen token), and show "your sessions"
from `ip` / `user_agent`.

## 7. Interview Line

**30 seconds:** Access tokens are short-lived JWTs, so a stolen one works for at most 15 minutes.
To stay logged in, the browser holds a random refresh token in an HttpOnly cookie, and we store
only its SHA-256 hash. Every refresh uses up the old token and issues a new one in the same
family. If an already-used token ever comes back, someone has a copy, so we revoke the whole
family and everyone involved has to log in again.

**3 minutes:**
1. **Mechanism:** 256-bit `SecureRandom` value, Base64url in a cookie (`HttpOnly`,
   `SameSite=Strict`, path `/api/v1/auth`); the DB row has the hash, the family id and
   `replaced_by`. Rotation = mark replaced + insert the successor.
2. **Concurrency:** `SELECT ... FOR UPDATE` on the token row gives exactly one winner; the loser
   sees `replaced_by` set and is treated as reuse (strict option, tested with two threads).
3. **A failure I saw:** the revoke ran and then the 401 exception rolled it back, so the family
   survived. Fix: `noRollbackFor` on the exception, and the caller must not open an outer
   transaction, because the outermost proxy decides; `REQUIRES_NEW` would deadlock on our own lock.
4. **Trade-off:** strict reuse detection logs the real user out too, and two simultaneous tabs can
   trigger it; a grace window is friendlier but gives a racing thief a chance.
5. **CSRF:** a cookie is sent automatically, so `/refresh` and `/logout` also need a double-submit
   token (`XSRF-TOKEN` cookie echoed in `X-XSRF-TOKEN`) and an Origin check; Bearer endpoints
   don't, because no other site can make the browser add an `Authorization` header.
6. **At scale:** a ShedLock-guarded job deletes rows a week past expiry (P2-T4), alert on reuse,
   keep the refresh path on the primary DB.
