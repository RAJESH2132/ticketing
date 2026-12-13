# RBAC and Ownership

## 1. What and Why

- **What:** authorization decides what a logged-in user may do. Two separate checks:
  - **RBAC** (role-based access control): may your **role** do this **kind** of action? Roles
    USER, ORGANIZER, ADMIN; checked on the method with `@PreAuthorize("hasRole('ADMIN')")`.
  - **Ownership:** is this **particular** resource yours? Checked in the application layer by
    loading with id **and** owner (`findByIdAndOwnerId(id, me)`); not found → **404**.
- **Why:** authentication (P1-T1, P1-T2) only proves who you are. Without authorization any
  logged-in user could lock accounts, edit other organizers' events or read strangers' bookings.
- **Status codes:** 401 = unknown caller (no or bad token); 403 = known caller, wrong role;
  404 = someone else's resource (a 403 would confirm it exists and enable **enumeration**).
- **Roles flow:** `user_roles` table → `roles` claim in the access token at login → Spring
  authorities `ROLE_*` → `@PreAuthorize`. A role change takes effect with the next access token
  (≤ 15 minutes).
- **Production failure it prevents: IDOR** (Insecure Direct Object Reference, OWASP API #1
  "Broken Object Level Authorization"). A user changes `/bookings/123` to `/bookings/124` and gets
  a stranger's booking: the role check passed, but nobody checked ownership. Also **mass
  assignment**: a request body with `"roles": ["ADMIN"]` must never promote the caller.
- **In this project:** IDOR is proven first on "my sessions" (ADR-008); events (P1-T4) and
  bookings (P1-T7) join the same role matrix and get their own IDOR tests.

## 2. Minimal How

Five pieces, in the order a request meets them:

1. **Roles in the database** (`V5__user_roles.sql`): one row per (user, role), PK on the pair,
   CHECK on the allowed values, `created_at` for audit. Every new user gets USER in the same
   transaction as the user row.
   ```sql
   CREATE TABLE user_roles(
       user_id uuid NOT NULL REFERENCES users(id),
       role varchar(20) NOT NULL,
       created_at timestamptz NOT NULL DEFAULT now(),
       CONSTRAINT pk_user_role PRIMARY KEY(user_id, role),
       CONSTRAINT ck_user_roles_role CHECK (role IN ('USER', 'ORGANIZER', 'ADMIN'))
   );
   ```
2. **Roles in the token**: `TokenService` reads `user_roles` once per token (login or refresh)
   and writes the `roles` claim, e.g. `"roles": ["ADMIN", "USER"]`.
3. **Claim → authorities** (`SecurityConfig`): a `JwtAuthenticationConverter` bean reads `roles`
   and adds the `ROLE_` prefix, so `ADMIN` becomes `ROLE_ADMIN`.
   ```java
   authorities.setAuthoritiesClaimName("roles");
   authorities.setAuthorityPrefix("ROLE_");
   ```
4. **RBAC on the method**: `@EnableMethodSecurity` once, then `@PreAuthorize` where needed.
   ```java
   @RestController
   @RequestMapping("/api/v1/admin/users")
   @PreAuthorize("hasRole('ADMIN')")   // checked BEFORE the method runs; no → 403 FORBIDDEN
   class AdminUserController { ... }
   ```
5. **Ownership in the query**: the caller comes from the token's `sub`, and the owner is part of
   the WHERE. Zero rows → 404.
   ```java
   UPDATE RefreshToken t SET t.revokedAt = :now
   WHERE t.familyId = :familyId AND t.userId = :userId AND t.revokedAt IS NULL
   ```
   ```java
   if (tokens.revokeFamilyOfUser(sessionId, me, now) == 0) throw new SessionNotFoundException();
   ```

Errors (SPEC 7.1, `GlobalExceptionHandler`): `AccessDeniedException` → 403 `FORBIDDEN`,
`*NotFoundException` → 404 `NOT_FOUND`, unreadable body or wrong path type → 400
`VALIDATION_FAILED`; no or bad token → 401 from the filter chain.

## 3. How It Breaks

| Failure | What you see | Seen here? |
| --- | --- | --- |
| **IDOR**: lookup or update by id alone (`revokeFamily(id)`, `findById(id)`) | a stranger's data or action succeeds: 200/204 instead of 404 | Drill 2: `expected: 404 but was: 204` |
| **Method security not enabled** | every `@PreAuthorize` silently ignored; app starts normally; USER can call ADMIN endpoints | Drill 3: USER, ORGANIZER and self-promotion → 204 |
| **Wrong authority prefix** (`"ROLE"` instead of `"ROLE_"`) | authorities `ROLEADMIN`; every `hasRole` check denies, even for real admins (403 everywhere) | 3a: test showed `["ROLEUSER", ...]` |
| **Wrong `@PreAuthorize` expression** (`"ROLE_ADMIN"` instead of `"hasRole('ADMIN')"`) | the string is SpEL, not a role name: evaluation error instead of a role check | 3b review |
| **403 for someone else's resource** | attacker enumerates ids: every 403 confirms a real record | design choice: 404 |
| **Mass assignment**: request body bound onto an entity | `"roles": ["ADMIN"]` or a chosen `id` in a body takes effect | Drill 4: ignored (DTOs) |
| **Unmapped denials** | 403 with empty body, 400 in Spring's default format, no `code`: clients can't branch | 3b: `No string field 'code'` |
| **Stale roles in a token** | a removed role keeps working until the access token expires (≤ 15 min) | 3a test: old token still `["USER"]` |
| **Revoked session still calls the API** | revocation stops the refresh token; the current access token works until `exp` | by design (notes Q12) |
| **Grant twice via `save()`** | no error, but `merge` overwrites `created_at`: the audit time is wrong | avoided by `existsById` first (notes Q10) |
| **Concurrent identical grants** | both pass `existsById`, second INSERT hits the PK → 500 | known gap (rare, admin-only) |
| **Same-name imports** | `javax.management.relation.Role`, Swagger `@RequestBody`, `java.nio...AccessDeniedException`: compiles, does the wrong thing | 3b review (notes Q9, Q10) |

## 4. How To Handle

| Failure | Guard | Proven by |
| --- | --- | --- |
| IDOR | owner in the query (`... AND user_id = :me`), `me` only from the token's `sub`; check in the application layer, never only in the controller | `MySessionsIntegrationTest` (two users), drill 1 |
| Method security off | `@EnableMethodSecurity` + tests that assert the **denial** (USER → 403), not only the success | `RoleMatrixIntegrationTest`, `AdminRoleGrantIntegrationTest`, drill 3 |
| Wrong prefix / mapping | converter tested directly with a hand-made `Jwt` | `UserRolesIntegrationTest` (claim → `ROLE_*`) |
| Enumeration | 404 for "not yours" and "doesn't exist" through ONE code path; identical body | `should_answerIdentically...` |
| Mass assignment | request DTOs (records) without role, status or id fields; roles changed only by the ADMIN endpoint | `should_ignoreRolesAndStatusInBody...`, drill 4 |
| Unmapped denials | handlers for `AccessDeniedException`, `HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException` → ProblemDetail + `code` | matrix asserts `FORBIDDEN` on 403 and `NOT_FOUND` on 404 |
| Stale roles / revoked sessions | short access-token TTL (15 min); a role change or revocation takes effect on the next token | `should_showNewRoleOnlyInNextAccessToken...` |
| Bad role data | DB CHECK + PK on `user_roles`; `@NotNull Role` in the DTO; unknown enum value → 400 | `UserRolesIntegrationTest`, `AdminRoleGrantIntegrationTest` |
| New endpoints forgetting checks | deny by default in the filter chain (`anyRequest().authenticated()`); every new endpoint adds a matrix row (ADR-008), and owned resources add a two-user IDOR test | matrix; P1-T4/P1-T7 acceptance |

## 5. How To Check

- Role matrix: `./mvnw test -Dtest=RoleMatrixIntegrationTest` (every caller × every endpoint).
- Ownership/IDOR: `./mvnw test -Dtest=MySessionsIntegrationTest`.
- Roles of a user: `SELECT role, created_at FROM user_roles WHERE user_id = '<id>';`
- Roles inside a token: decode the middle part of the JWT (Base64url) → `"roles": [...]`.
- By hand (local profile): `GET /api/v1/users/me/sessions`, `DELETE /api/v1/users/me/sessions/{id}`
  with `Authorization: Bearer <token>`.

### 5a. Evidence (2026-12-13)

- Red first: 3a `UserRolesIntegrationTest` 9/9 red (`relation "user_roles" does not exist`, no
  converter bean); 3b 10/20 red (endpoint missing); 3c sessions 8/9 + matrix 6/20 red.
- Bugs the tests caught on the way: authority prefix `"ROLE"` → `ROLEUSER` (every role check
  would silently deny); missing error mapping → 403/400 without `code`; a matrix 404 row passing
  against a MISSING endpoint (fixed: 404 rows must carry `code: NOT_FOUND`).
- Green: `./mvnw verify` → 152 tests, 0 failures, 0 Checkstyle violations, BUILD SUCCESS.

### 5b. Break-it drills

Run by Claude at the learner's request (2026-12-13), each with a prediction first. All four
matched the prediction.

1. **IDOR by hand** (`local` profile, curl). Ana and Bob each log in; Ana reads Bob's session id
   and tries to revoke it. Prediction: 404 NOT_FOUND, identical to a made-up id, Bob unaffected.
   Actual:
   ```
   --- ATTACK: Ana deletes Bob's session
   {"detail":"Session not found.","status":404,"title":"Not Found","code":"NOT_FOUND","traceId":"9a3a9d19-..."}
   --- Ana deletes a made-up id
   {"detail":"Session not found.","status":404,"title":"Not Found","code":"NOT_FOUND","traceId":"4e2c6afe-..."}
   --- Bob's sessions afterwards
   {"items":[{"id":"2d13b6bd-...","userAgent":"Bob-Phone","ip":"0:0:0:0:0:0:0:1",...}]}
   --- control: Bob deletes his OWN session → status 204, list afterwards {"items":[]}
   ```
   The two 404s differ only in `traceId`: Ana cannot tell "exists, not yours" from "doesn't
   exist". Ana's own list showed only her session.

2. **Remove the ownership check** (the realistic mistake: reuse the existing method). In
   `SessionService.revoke`: `tokens.revokeFamilyOfUser(sessionId, userId, now)` →
   `tokens.revokeFamily(sessionId, now)`. Prediction: the 2 IDOR tests red, the other 7 green,
   the matrix does not notice (a random id still matches 0 rows). Actual:
   ```
   MySessionsIntegrationTest: Tests run: 9, Failures: 2
     should_return404AndKeepBobLoggedIn_when_anaRevokesBobsSession   expected: 404 but was: 204
     should_answerIdentically_when_sessionIsSomeoneElsesOrDoesNotExist expected: 404 but was: 204
   RoleMatrixIntegrationTest: 20/20 green
   ```
   Cause: without `user_id = :userId` the UPDATE revokes ANY family whose id you know. Lesson:
   only a test with TWO users catches IDOR; a role matrix with random ids cannot. Undone with
   `git checkout --`.

3. **Remove the role check**: comment out `@EnableMethodSecurity`. Prediction: app starts with
   no warning; USER and ORGANIZER get 204 on the admin endpoint; Bob can make himself ADMIN.
   Actual:
   ```
   RoleMatrixIntegrationTest [6] USER → GRANT_ROLE        expected: 403 but was: 204
   RoleMatrixIntegrationTest [7] ORGANIZER → GRANT_ROLE   expected: 403 but was: 204
   AdminRoleGrantIntegrationTest should_return403ForbiddenAndChangeNothing_when_userCallsIt
                                                          expected: 403 but was: 204
   Tests run: 28, Failures: 3   (the context started normally: nothing warned)
   ```
   Cause: `@PreAuthorize` is only an annotation; without method security nobody reads it. The 401s
   stayed green (they come from the filter chain, a different layer). Undone with `git checkout --`.

4. **Role escalation via request bodies** (`local` profile, curl). Eve registers with
   `"roles":["ADMIN"]` and a chosen `"id"`, then grants herself ADMIN. Prediction: 201 with a
   server id, token roles `["USER"]`, self-grant 403. Actual:
   ```
   register: {"id":"70a4de30-...","email":"eve-21576@example.com","displayName":"Eve"}  status 201
   token payload: {"sub":"70a4de30-...","aud":"ticketing-api","roles":["USER"],...}
   self-grant: {"detail":"You may not do this.","status":403,"title":"Forbidden","code":"FORBIDDEN",...}
   user_roles for Eve: USER
   ```
   The chosen id and the roles were ignored (the DTO has no such fields: mass assignment
   impossible), and the 403 does not say which role is missing.

## 6. Trade-offs

| Decision | Chosen | Alternative | Cost of our choice |
| --- | --- | --- | --- |
| Where roles are read per request | **from the signed token** (no DB lookup) | load roles from the DB on every request | role changes apply only with the next token (≤ 15 min); in exchange no per-request query and the API stays stateless |
| Roles storage | **join table `user_roles`, separate `UserRole` entity** | `@ElementCollection` on `User`, or one `role` column | one more entity and repository; in exchange several roles per user, `created_at` from the `Clock`, visible SQL (notes Q5) |
| Where RBAC is checked | **`@PreAuthorize` on the controller class** | URL rules in `SecurityConfig` (`requestMatchers("/admin/**").hasRole(...)`) | needs `@EnableMethodSecurity` (silent if missing, drill 3); in exchange the rule sits next to the code it protects and survives URL changes |
| Response for someone else's resource | **404** | 403 | the legitimate owner of a typo'd id also sees 404; in exchange no enumeration |
| How ownership is checked | **owner in the query** (`WHERE id = ? AND owner = ?`) | load, then compare in Java | needs a dedicated query per use case; in exchange one code path, nothing to forget, identical answers |
| Role model | **3 global roles + ownership columns** | per-resource roles (ReBAC, e.g. `event_members`) | can't express co-organizers or door staff; add only when a feature needs it (notes Q3) |
| First ADMIN | **seeded by SQL**, no endpoint | a bootstrap endpoint or a config flag | one manual step per environment; in exchange no endpoint that could create an admin |
| Granting twice | **idempotent 204** (`existsById` first) | 409 Conflict | a racing double grant can still hit the PK (500, rare); in exchange retries and double clicks are harmless |
| Instant revocation | **not done** (stateless) | deny-list of `jti` / session ids checked per request | up to 15 min of access after revocation; a deny-list would cost a lookup (Redis) per request |

## 7. Interview Line

**30 seconds:** "I separate two checks. Role-based access decides what *kind* of action you may
do: USER, ORGANIZER or ADMIN. Ownership decides whether *this particular* booking or session is
yours. Roles live in a `user_roles` table, are copied into the signed JWT at login, and Spring maps
them to authorities that `@PreAuthorize` checks before the method runs. Ownership is part of the
database query itself, `WHERE id = ? AND owner = me`, with 'me' taken from the token, never from the
URL. If nothing matches I return 404, not 403, so nobody can probe which ids exist. Every endpoint
is in a role-by-endpoint test matrix, and every owned resource has a two-user IDOR test."

**3 minutes:** the 30-second answer, then:

1. **Mechanism.** Unknown caller → 401 from the filter chain; known caller, wrong role → 403
   from `@PreAuthorize` (needs `@EnableMethodSecurity`); someone else's resource → 404 from the
   application layer. A `JwtAuthenticationConverter` turns the `roles` claim into `ROLE_*`
   authorities, so `hasRole('ADMIN')` means "the token says ADMIN". No database lookup per request.
2. **IDOR, concretely.** For "my sessions" the revoke is a single
   `UPDATE ... WHERE family_id = :id AND user_id = :me`. Zero rows means "not yours" or "doesn't
   exist": one code path, so the two cases cannot drift apart or leak through different messages
   or timing.
3. **Failures I actually saw.** When I swapped that query for the generic `revokeFamily(id)`,
   exactly the two-user IDOR tests went red (404 → 204), while the role matrix stayed green: RBAC
   tests do not catch IDOR. When I removed `@EnableMethodSecurity`, the app started without a
   warning and a plain USER could make himself ADMIN; only tests asserting the 403 caught it. A
   missing underscore in the `ROLE_` prefix would have silently denied every admin.
4. **Trade-off.** Roles in a stateless token mean a role change or a revoked session takes effect
   only with the next access token, up to 15 minutes. I accept that for no per-request lookup; if
   it were too long I'd shorten the TTL or add a Redis deny-list of session ids, which costs a
   lookup per request.
5. **At larger scale.** Three global roles plus owner columns cover this product. If we needed
   per-resource permissions (co-organizers, door staff), I'd move to relationship-based access
   (`event_members(event_id, user_id, role)`) or a policy engine, and keep the same rule: the check
   lives in the query or the service, and every endpoint stays in the matrix.
