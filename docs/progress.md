# Progress

## Current: Phase 1, P1-T5 Catalog read side (started 2026-12-26, branch `phase1/catalog-read`). P1-T4 done (PR #8, 71ace60, 2026-12-26)

Revision plan (learner, 2026-12-26): revise task by task (P1-T1 … P1-T12) after Phase 1 is
complete, using the notes, docs/review-queue.md, the playbook cards and the diagrams.

Working style: the learner writes and runs the code; Claude explains, hints and reviews.
Every question asked goes into `docs/notes/p0-t1-repo-and-build.md`.

### Done so far (2026-11-30)

- [x] Feature Loop step 1, EXPLAIN: check questions answered (dependencyManagement needed
      a correction; see notes Q1 and Q11)
- [x] Step 2, CARD: `docs/playbook/maven-multi-module.md`, section 1 "What and Why" written
- [x] Folder structure: `libs/shared`, `apps/ticketing-app`, main and test source trees
- [x] Root `pom.xml`: coordinates, `packaging pom`, `<modules>`, `dependencyManagement` for `shared`
- [x] `libs/shared/pom.xml`: parent + artifactId
- [x] `apps/ticketing-app/pom.xml`: parent + artifactId + dependency on `shared` (no version)
- [x] Notes Q1–Q12 written

### Done 2026-12-01

- [x] Maven wrapper (3.9.16 + SHA-256); found and fixed the missing-final-newline bug (Q14)
- [x] First builds: `./mvnw -v`, `validate` (reactor order proven by experiment, Q9), `compile`
- [x] Spring Boot 4.2.0 parent, `java.version=21`, `TicketingApplication`
- [x] Test deps (`spring-boot-starter-test`, ArchUnit 1.5.1, test scope)
- [x] Fixture `internalaccess` (OrderService → payments.internal.PaymentRepository)
- [x] `ModuleRulesTest`: red 1 (compile error), red 2 (useless rule → assertion failure, Q21)
- [x] `ModuleRules.moduleOf` written by the learner (Q22)
- Split agreed: the learner writes interview-relevant code and plain tests; Claude writes
  tooling plumbing (ArchUnit conditions, plugins) and explains it.

- [x] `moduleOf` unit test (learner); real rule → green (Q23)
- [x] Compliant + cycle fixtures, `modulesAreFreeOfCycles`, `ModuleBoundaryTest` (6 tests green)
- [x] Quality gates in the parent: enforcer, toolchains, Spotless, Checkstyle, JaCoCo
- [x] `.gitignore`, `.gitattributes`, `.githooks/pre-commit`; `git init` (local only), files staged
- [x] Card sections 2-7 filled
- [x] `./mvnw verify` → BUILD SUCCESS, 6 tests, 0 Checkstyle violations

- [x] gitleaks installed, hook tested (blocked a fake token; clean staging passes)
- [x] Break-it drills 1-4 run by the learner, outputs in card section 5b
      (1 ArchUnit boundary, 2 slf4j convergence, 3 JDK 17 enforcer, 4 Spotless)
- [x] `./mvnw clean verify` → BUILD SUCCESS after removing the drill files
- [x] Testing guide: `docs/notes/p0-t1-testing-explained.md`
- [x] Main-code guide: `docs/notes/p0-t1-main-code-explained.md`
- [x] `spring-boot-maven-plugin` added to the app POM (learner): real fat jar, `java -jar` starts
- [x] ADR-001 (version pins) written: `docs/adr/ADR-001-version-pins.md`. Pulled forward from
      P0-T5 because SPEC section 3 says to record pins at project start.

- [x] Notes Q26 (Maven lifecycle and commands), Q27 (Jackson pin: no gate catches it, tested)
- [x] Feature Loop step 7, quiz: answered by Claude at the learner's request, so all 3
      questions went to `docs/review-queue.md` for the learner to re-answer later

- [x] Step 8: first commit `90d6c9d` by the learner (gitleaks hook ran)
- [x] **Acceptance:** fresh `git clone` + `./mvnw verify` → BUILD SUCCESS, 6 tests, repackage,
      Spotless clean, 0 Checkstyle violations (2026-12-01). **P0-T1 done.**

### P0-T2 Local infrastructure (2026-12-02)

- [x] Explain + 2 check questions (Q2 running vs healthy was mixed up → review queue)
- [x] Card `docs/playbook/docker-compose-local.md`: all 7 sections
- [x] Test first: `infra/compose/smoke-test.sh` (red: missing compose file)
- [x] Build (learner): `.env.example`, `docker-compose.yml` with postgres, redis, mailpit, mock-oauth2
- [x] Smoke test green: all healthy, memory limits, data survives down + up
- [x] Break-it drills 1-3 (old PG data path, unhealthy Redis, missing env var), evidence in card
- [x] ADR-001: image versions added
- [x] Verify: `./mvnw verify` exit 0, smoke test ALL CHECKS PASSED
- [x] Quiz answered by the learner (Q1 good; Q2, Q3 partial → review queue)
- [x] Commit 5b65d8a on `phase0/local-infra`, PR #1, squash-merged into main as 235529d
      (learner keeps the branch; after a squash merge `git branch -d` would refuse anyway)

### P0-T3 Application skeleton (started 2026-12-03, branch `phase0/app-skeleton`)

- [x] 3a Explain + 2 check questions (both correct)
- [x] 3a Card `docs/playbook/spring-profiles-config.md`: section 1, drills in section 5
- [x] 3a Tests first: `BookingPropertiesTest`, `ProfileGroupsTest`, `TicketingApplicationTest`
- [x] 3a Build (learner): `BookingProperties` record, validation starter, `application.yml` (groups + booking), `@ConfigurationPropertiesScan`
- [x] 3a Drills: remove `@Validated`; unit-less `hold-ttl: 10` → 10 ms. Fix kept: `@DurationMin(minutes = 1)` + test. 13 tests green
- [x] 3b Postgres + Flyway V1; `test` without DB; `local` via .env; checksum drill (commit 2178903)
- [x] 3c Actuator health, prod exposure test (404s), RequiredProdSecrets fail-fast; 22 tests green
- [x] 3d RequestIdFilter (learner) + JSON logs in prod; flaky-test fix (Q21); 29 tests green
- [x] 3e springdoc (local only, prod 404) + ClockConfig (learner) + FixedClockTestConfig; 33 tests green (commit afd8eea)
- [x] Cards for P0-T3 complete: spring-profiles-config, flyway-migrations, actuator-health, request-id-logging, openapi-and-clock
- [x] Quiz answered by Claude at the learner's request (all 3 → review queue); PR #2 squash-merged as e70ee84

### P0-T4 CI (2026-12-06)

- [x] Explain + 2 check questions (both correct)
- [x] `.github/workflows/ci.yml` (learner): checkout v7, setup-java v6 (JDK 21, Maven cache), `./mvnw -B verify`, gitleaks 8.30.1 checksum-verified
- [x] Green on PR #3 and on `main` after merge (2fd0d41)
- [x] Drill: failing test → build step red, gitleaks skipped; revert → green
- [x] Repo made public; ruleset `main` (PR required, `build` check required + up to date, no force push, no deletion); squash-only merges
- [x] Quiz answered by the learner (all 3 partial → review queue); CI card complete

### P0-T5 Docs scaffold (2026-12-06)

- [x] Explain + 2 check questions (Q1 correct; Q2 partial → review queue)
- [x] ADR-002 modular monolith first; ADR-003 database is the source of truth for seats
- [x] README skeleton (CI badge, quick start, honest feature table, no invented results)
- [x] `docs/playbook/_template.md` and `docs/playbook/README.md` index

## Phase 0 gate (SPEC 12), checked 2026-12-06

| Line | Evidence |
| --- | --- |
| Clean clone builds with `./mvnw verify` | P0-T1 clean-clone check; CI builds a fresh clone on every push |
| Compose `core` healthy | `infra/compose/smoke-test.sh` → `ALL CHECKS PASSED` (4 healthy, limits set, data survived down + up) |
| CI green | green on `main` after PR #3 (`2fd0d41`); `build` is a required check |
| `prod`-profile startup test passes | local `./mvnw verify` → `Tests run: 33, Failures: 0`, BUILD SUCCESS |
| ADR-001 to 003 written | `docs/adr/ADR-001..003` |

## Phase 0 walkthrough

The foundation is a Maven multi-module build (parent on the Spring Boot 4.2 BOM, `libs/shared`,
`apps/ticketing-app`) with every version pinned (ADR-001), a checksum-verified Maven wrapper and
quality gates on every build: enforcer (Maven, JDK 21, dependency convergence), Spotless,
Checkstyle, JaCoCo and ArchUnit module rules that are themselves tested with fixtures. A gitleaks
hook blocks secrets locally and in CI. Docker Compose runs Postgres, Redis, Mailpit and
mock-oauth2-server with health checks, memory limits and named volumes, proven by a smoke test.
The app uses profiles (`local`, `test`, `it`, `prod`) with typed, validated settings; Flyway
migrates the schema (tested on real Postgres via Testcontainers); Actuator exposes only health,
and a prod test proves sensitive endpoints and Swagger return 404 while missing secrets stop
startup by name; every request carries an `X-Request-Id` in the MDC and production logs are JSON;
time comes from an injected UTC `Clock`. GitHub Actions runs the full `verify` plus gitleaks on
every PR and merge, and a ruleset makes a green, up-to-date build required for `main`.

Lessons that came from drills and red tests: a unit-less `hold-ttl: 10` is 10 ms
(`@DurationMin`); Spring Boot keeps an unresolved `${DB_URL}` as literal text
(`RequiredProdSecrets`); Postgres 18 needs the volume at `/var/lib/postgresql`; editing an applied
migration stops startup and fresh-database tests can't catch it; logging is JVM-global, so a
test must own the context it asserts on; CI reports but only blocks once a rule requires it.

Open weak spots: see `docs/review-queue.md` (15 items, several quiz answers given by Claude).


### P1-T1 Local authentication (started 2026-12-06, branch `phase1/local-auth`, not pushed yet)

- [x] Explain + 2 check questions (both partial → review queue)
- [x] 1a register: V2 users (citext), `User` entity, `UserRepository`, `RegistrationService`,
      `RegisterController` + record DTOs, `ApiException` + `GlobalExceptionHandler` (all learner-written)
- [x] Found: case-sensitive duplicate check (citext vs text param); constraint caught it → 409 fix
- [x] Drill: bcrypt cost measured (cost 12 = 232 ms) → `BCRYPT_STRENGTH = 12`; commits 4847661, 875d30a
- [x] 1b (2026-12-07): SecurityConfig (stateless, deny by default), JwtKeyConfig (RSA key,
      JwtEncoder/JwtDecoder with iss + aud validators), SecurityProperties, TokenService,
      LoginService (dummy-hash timing), login, `/users/me`, prod keys from env, JWKS endpoint.
      `./mvnw verify` → 48 tests, 0 failures, BUILD SUCCESS. Notes Q15, Q16. Commit 5d65a0e.
      Flow map: `docs/notes/p1-t1-auth-flow.md` (update after every part).
- [ ] 1c refresh rotation (in progress, 2026-12-07, not committed):
  - [x] Explain + 2 check questions (Q2 partial → review queue; notes Q17)
  - [x] Decision: strict concurrent refresh (option A) → ADR-005
  - [x] Card `refresh-rotation.md` section 1
  - [x] Tests first: `RefreshIntegrationTest` (9 tests), red as expected; Flyway test expects 1-3
  - [x] D1 data: `V3__refresh_tokens.sql`, `RefreshToken`, `RefreshTokenRepository` (notes Q18, Q19)
  - [x] D2 (2026-12-08) `RefreshTokenService` (random token, SHA-256, rotate, reuse → revokeFamily),
        `InvalidRefreshTokenException`, `refreshTokenTtl` (7d, min 1h). Compiles. The
        @Transactional rollback trap is left in on purpose; D3 tests expose it
  - [x] D3 (2026-12-08) `refresh-cookie` settings (nested record, prod `secure: true`),
        `LoginService` returns `IssuedTokens` + non-transactional `refresh`, `LoginController`
        sets the cookie and serves `POST /auth/refresh`, SecurityConfig permitAll for refresh
  - [x] Break-it 1: rollback trap (2 tests red: expected 401, was 200) → `noRollbackFor` → 9/9 green
  - [x] Break-it 2: stolen refresh token replayed by hand with curl (200 / 401 / 401, DB shows
        the family revoked); evidence in the card
  - [x] `./mvnw verify` → 57 tests, 0 failures, 0 Checkstyle violations, BUILD SUCCESS
  - [x] Card `refresh-rotation.md` sections 2-7; flow map §6b + changelog; notes Q20-Q24
  - [ ] D3 check questions (HttpOnly cookie vs JSON body; why `Path=/api/v1/auth`) → learner
  - [x] Commit 5aebaee (learner)
- [ ] 1d (started 2026-12-09) logout, CSRF + Origin check, attack tests; quiz; PR
  - [x] Explain + 2 check questions (both correct; notes Q25); decision: missing Origin → 403
  - [x] Tests first: `LogoutIntegrationTest` (5), `CsrfProtectionIntegrationTest` (8),
        `ForgedAccessTokenIntegrationTest` (6); `RefreshIntegrationTest` now calls refresh with
        CSRF + Origin (`postFromFrontend` helper). Red as expected: Csrf 7/8 fail, Logout 4/5
        fail; Forged 6/6 and Refresh 9/9 green (1b/1c defences already hold)
  - Carry-over to P2-T4: nightly ShedLock job deleting refresh_tokens a week past expiry (notes Q26)
  - [x] Build: logout (`revokeFamilyOf`, 204 + `Max-Age=0`), CSRF (`csrf.spa()` + matcher for
        refresh/logout, token loaded at login), `OriginCheckFilter` + `cors-allowed-origins`
  - [x] Found: `ResponseEntity.header(SET_COOKIE)` replaced the XSRF cookie (Spring 7 header
        adapter) → cookies added with `HttpServletResponse.addHeader`
  - [x] `./mvnw verify` → 76 tests, 0 failures, 0 Checkstyle violations, BUILD SUCCESS
  - [x] Notes Q25-Q30
  - [x] Break-it: forged cross-site POSTs A-D → 403, real frontend → 200 (learner, curl; card
        refresh-rotation 5b drill 3); forged access tokens (authn-jwt 5b)
  - [x] Cards complete: authn-jwt (2-7), password-hashing (2-4, 6-7, drill 2), refresh-rotation
        (+ drills 3-4, 5c logout/CSRF); flow map §2, §4, §6b, new §6c, §7, §8 + changelog
  - [x] Quiz answered by the learner: Q1, Q2 partial, Q3 not yet → review queue (notes Q31)
  - [x] Commit, push, PR #5 squash-merged into main as 9e6fa73 (2026-12-10). **P1-T1 done.**

### P1-T2 Google and Microsoft login (DONE, PR #6, 71b9454)

- [x] Explain + 2 check questions (both correct; notes Q1)
- [x] Cards `oauth2-oidc-pkce.md`, `account-linking.md`: section 1
- [x] Decisions (learner asked Claude to decide, documented in detail; notes Q2, Q3):
      ADR-006 login state in a short-lived session on a separate `/oauth2/**` chain (SameSite=Lax);
      ADR-007 identity = (provider, sub), link only on verified email, `users.email` nullable (V4)
- [x] Learner explored mock-oauth2-server by hand (interactive login, code exchange, ID token,
      one-time codes, PKCE enforced; notes Q5); compose: `JSON_CONFIG {"interactiveLogin": true}`
- [x] 2a tests first: `SocialLoginIntegrationTest` (5), mock OIDC container in the test base,
      `it` tests run with `mock-oidc`; `ProdProfileTest` dummy GOOGLE_/MICROSOFT_ secrets + fail-fast
      names them; Flyway expects 1-4. Red: Social 5/5, Flyway 1/1; Login 8/8 still green
- [x] Dependency `spring-boot-starter-oauth2-client` (Security 7.2: PKCE on by default,
      `requireProofKey = true`)
- [x] Notes Q6-Q12 (learner questions: the hand exploration as a story, code_verifier vs client
      secret, what Google returns, NULL email, why two tables, different login methods)
- [x] B1 `V4__user_identities.sql`: full text given in chat, typed in by the learner → Flyway test
      green (migrations 1-4). Notes Q13 (provider / provider_subject)
- [x] 2a build B1 V4 migration, B2 Provider + UserIdentity + repo + registerSocial, B3 config (mock-oidc/real-oidc yml, session cookie Lax + prod secure, SocialLogin redirects, 4 prod secrets): ProdProfileTest 13, ProfileGroupsTest 2, LoginIntegrationTest 8, Flyway 1 green (2026-12-10)
- [x] B4 SocialLoginService (find-or-create + refresh token, one transaction): SocialLoginServiceIntegrationTest 3/3 green (2026-12-10)
- [x] B5 5a RefreshCookies extracted from LoginController (one cookie maker for both logins; P1-T1 tests 30/30 green); 5b SocialLoginSuccessHandler (learner A-D, Claude filled E, F + 2 compile fixes), compiles (2026-12-11)
- [x] B6 second filter chain `socialLoginChain` @Order(1) (`/oauth2/**`, `/login/oauth2/**`, IF_REQUIRED, oauth2Login + success/failure handlers), API chain @Order(2). SocialLoginIntegrationTest 5/5 green; full `mvnw verify` 84 tests, BUILD SUCCESS (2026-12-11). 2a DONE
- [x] 2b linking rules (ADR-007): tests first `SocialAccountLinkingIntegrationTest` 6 (red 4, 2 guard tests green), learner wrote linkOrCreateUser + existingUserWithVerifiedEmail + displayNameFrom → 14/14 social tests green (2026-12-11)
- [x] 2c part 1 failure paths: tests first `SocialLoginFailureIntegrationTest` 6 (3 red: failed attempt kept the session, 2 × LOCKED user logged in; 3 guards green: tampered state, replayed callback, cancel at provider). Learner: status check in SocialLoginService, SocialLoginFailureHandler (invalidate + redirect), success handler catch, SecurityConfig wiring → 17/17 green (2026-12-11)
- [x] 2c part 2 Microsoft per-tenant issuer: tests first `MicrosoftIssuerValidatorTest` 10 (unit, no network); `MicrosoftIssuerValidator` + `IdTokenValidationConfig` (JwtDecoderFactory bean, adds shape+tid check only for microsoft without fixed issuer; blanks filled by Claude on request). Checkstyle MagicNumber in displayNameFrom (Claude 2b skeleton used literal 100) → constants. Full `mvnw verify` 106 tests BUILD SUCCESS (2026-12-11). 2c DONE
- [x] 2d break-it: 1 provider down (1a browser fails, app fine; 1c app refuses to start: issuer discovery), 2 tampered state → error page, 3 stolen code via redirect_uri → refused in attacker browser (state) and same browser (token endpoint redirect_uri binding; PKCE probe), 4 takeover → separate user with NULL email, verified → link. Drills 1-2 learner, 3-4 Claude on request. Notes Q28 (2026-12-11)
- [x] Cards `oauth2-oidc-pkce.md` and `account-linking.md` sections 2-7 complete (2026-12-11)
- [x] Quiz (5 questions folding in the 10 open check questions): answered by Claude on request, notes Q29; all 5 added to review-queue (2026-12-11)
- [x] Commit, push, PR #6 squash-merged into main as 71b9454 (2026-12-11). **P1-T2 done.**
- Open (optional, SPEC "Accept"): one manual login with a REAL Google or Microsoft account (free app registration); not done yet.
- Decision 2026-12-10: GitHub login NOT now (learner: "leave GitHub for now"); design fits it later
  (plain OAuth2, numeric id as subject, /user/emails for verification; notes Q14)
- Note: SPEC "Accept" wants one manual login with real Google/Microsoft accounts (free app
  registrations in Google Cloud and Microsoft Entra); local dev and tests use mock-oauth2-server.
  Ask the learner when we get there.

### P1-T3 Authorization (DONE, PR #7, 91a9eaf)

Plan (4 parts, ~3-4 sessions; agreed with the learner 2026-12-11):
- 3a real roles: migration `user_roles` (SPEC 5: user_id, role USER/ORGANIZER/ADMIN, PK both);
  new users get USER; `TokenService` puts the REAL roles in the `roles` claim (today hard-coded
  `List.of("USER")`, TokenService line ~39); map claim → `ROLE_*` authorities (JwtAuthenticationConverter).
- 3b RBAC: `@EnableMethodSecurity` + `@PreAuthorize`; a first ADMIN-only endpoint (e.g. lock a user
  / change roles); parameterized role-by-endpoint matrix test (anonymous/USER/ORGANIZER/ADMIN ×
  endpoints → 401/403/200); roles never bindable from request bodies (mass assignment).
- 3c ownership + IDOR: ownership in the application layer (`findByIdAndOwnerId` → else 404, not
  403); "my sessions" feature on refresh-token families: list `/users/me/sessions`, revoke one
  `/users/me/sessions/{id}`; someone else's id → 404.
- 3d break-it (change an id → 404; remove a check → test red; role escalation via body), card
  `rbac-and-ownership`, quiz, PR.

Status:
- [x] Step 1 EXPLAIN given (2026-12-13): authn vs authz, RBAC vs ownership (hotel analogy), IDOR,
      401 vs 403 vs 404, roles in JWT (role change effective after ≤ 15 min).
- [x] 2 check questions answered by the learner after reading the study notes: both correct
      (notes Q1; tip: use the word "enumeration").
- [x] Decision (learner: "go with what you recommend"): option A, IDOR proven on "my sessions"
      in P1-T3; P1-T4/P1-T7 add events/bookings to the same matrix + their IDOR tests → ADR-008.
- [x] Step 2 CARD: `docs/playbook/rbac-and-ownership.md` section 1.
- [x] 3a tests first (Claude, 2026-12-13): `UserRolesIntegrationTest` (9: USER on register, USER on
      social create, no second USER on social link, CHECK unknown role, PK duplicate, real roles in
      token, new role only in the next token via refresh, claim → ROLE_* authorities, no claim →
      none); Flyway test expects 1-5. Red as expected: 9/9 + Flyway red (`user_roles` missing,
      no `JwtAuthenticationConverter` bean); LoginIntegrationTest 8/8 still green.
- [ ] 3a build (learner): V5 migration → roles on new users → TokenService real roles → converter.
  - [x] Step 1 V5 `user_roles` (learner; Claude filled PK, quoted CHECK values, backfill; added
        `created_at` on request, notes Q4). Flyway + unknown-role test green.
  - [x] Step 2 (option A, notes Q5): `Role`, `UserRole` (@EmbeddedId record), `UserRoleRepository`,
        USER granted in `RegistrationService` and the social create branch (learner).
        10 run: 6 green, 4 red as expected (token ×2, converter ×2). Spotless not yet applied.
  - [x] Step 3 `TokenService` reads roles from `user_roles` (learner; tip: `name()` over `toString()`).
  - [x] Step 4 `JwtAuthenticationConverter` bean in SecurityConfig (claim `roles`, prefix `ROLE_`).
        Red first: learner prefix `"ROLE"` → `ROLEUSER`; test also hit Spring Security 7's
        `FACTOR_BEARER` authority → test now ignores `FACTOR_*` (notes Q7).
  - [x] `./mvnw verify` (2026-12-13) → 115 tests, 0 failures, Spotless clean, 0 Checkstyle
        violations, BUILD SUCCESS. **3a done.**
- [x] Commit 3a (learner): fdb5ad4. Notes Q8 (converter bean: what calls it) + flow map 3a update
      came after the commit → go into the 3b commit.
- [ ] 3b RBAC (started 2026-12-13). First ADMIN endpoint = grant a role
      (`POST /api/v1/admin/users/{id}/roles {"role"}` → 204, idempotent; 404 NOT_FOUND unknown user;
      400 VALIDATION_FAILED bad/missing role; 403 FORBIDDEN with ProblemDetail). Reason: P1-T4 needs a
      way to make organizers; SPEC Phase 2 audits "role changes". First ADMIN is seeded by SQL.
  - [x] Tests first (Claude): `RoleMatrixIntegrationTest` (3 endpoints × 4 callers = 12 cases),
        `AdminRoleGrantIntegrationTest` (8 incl. mass assignment on register); base helper `call(...)`.
        Compile OK; first run blocked: Docker not running (Testcontainers "no valid Docker environment").
  - [x] Red run (Docker up): 20 run, 10 red. Admin 7/8 red (endpoint missing → Spring's 404);
        matrix 3/12 red (USER, ORGANIZER, ADMIN on grant → 404); green guards: /users/me row,
        JWKS row, ANONYMOUS on grant → 401 (security runs before routing), mass assignment.
  - [ ] Build (learner): `@EnableMethodSecurity`, controller + DTO, service, 403/404/400
        error mapping.
    - [x] Pieces 1-5 (learner; review notes Q9, Q10: two auto-import traps, SpEL in @PreAuthorize).
          Run without piece 6: 20 run, 16 green, 4 red, all "No string field 'code'": the 3 × 403
          (empty body from Spring Security) and SUPERUSER (Spring's default 400 body).
    - [x] Piece 6: AccessDeniedException → 403 FORBIDDEN, HttpMessageNotReadableException → 400.
  - [x] `./mvnw verify` (2026-12-13) → 135 tests, 0 failures, 0 Checkstyle violations,
        BUILD SUCCESS. **3b done.**
- [x] Commit 3b (learner): 2b98269.
- [ ] 3c ownership + IDOR on "my sessions" (started 2026-12-13)
  - [x] Explain (notes Q11: session = refresh-token family; owner in the WHERE → 0 rows → 404)
        + 2 check questions (both partial → review queue; notes Q12)
  - [x] Tests first (Claude): `MySessionsIntegrationTest` (9: list only mine, no tokens/hashes,
        one entry per login after refresh, logged-out not listed, revoke mine → that device 401 +
        other device 200, already revoked → 404, IDOR Bob's id → 404 + Bob still logged in,
        Bob's id vs random id identical, non-UUID → 400 VALIDATION_FAILED); matrix + MY_SESSIONS
        (401/200/200/200) and REVOKE_SESSION random id (401/404/404/404); `call(...)` takes headers.
        Red run (2026-12-13): sessions 8/9 red, matrix 6/20 red. Test fix (Claude): matrix 404 rows
        passed against the MISSING endpoint (Spring's 404) → matrix now also requires code
        NOT_FOUND on 404s. "Never expose tokens" green trivially until the list exists.
  - [x] Build: learner wrote pieces 1, 2, 6 in part; asked Claude to check and fill the rest
        (notes Q13). Two skeleton bugs of Claude's found by the run: `--` in JPQL, nested
        `SessionRow` (binary name `$`) → own file `infra/SessionRow.java`.
  - [x] `./mvnw verify` (2026-12-13) → 152 tests, 0 failures, 0 Checkstyle violations,
        BUILD SUCCESS. **3c done.**
- [x] Commit 3c (learner): cae6c0e.
- [ ] 3d (started 2026-12-13): break-it drills (learner runs, pastes output) → card 2-7 → quiz → PR.
  - [x] Drills run by Claude on request (notes Q14), all 4 matched predictions; evidence in card 5b.
  - [x] Card `rbac-and-ownership.md` sections 2-4, 6 and 7 written by Claude at the learner's request (2026-12-13); card complete. Interview line → review queue.
  - [x] Quiz answered by Claude at the learner's request; all 3 → review queue (notes Q15).
  - [x] README feature table (auth rows were still "Planned" after P1-T1/T2) + playbook index Phase 1.
  - [x] verify 152 tests green; docs commit df5f57e; PR #7 squash-merged into main as 91a9eaf (2026-12-13). **P1-T3 done.**
  - Drills: 1 IDOR by hand (curl), 2 remove ownership check (revokeFamily), 3 remove
    @EnableMethodSecurity, 4 role escalation via register body + self-grant (curl).

### P1-T4 Catalog write side (CURRENT, branch `phase1/catalog-write`)

Plan (4 parts, proposed 2026-12-14):
- 4a `catalog` module; V6 `venues` + `venue_sections`; `POST/GET /venues` (ADMIN or ORGANIZER).
- 4b events: create/update (owner or ADMIN, If-Match), state machine DRAFT -> PUBLISHED ->
  CANCELLED; role matrix rows + IDOR test (ADR-008).
- 4c shows + `show_pricing` + all `show_seats` in one transaction; seat count = sections x rows x
  seats; 5,000 seats < 1 s.
- 4d break-it 10,000 seats default vs `batch_size` + `order_inserts` (record both); cards
  `jpa-entity-lifecycle`, `batch-inserts`; quiz; PR.

Status:
- [x] Step 1 EXPLAIN (2026-12-14); both check questions correct (notes Q1, with interview add-ons).
- [x] Decision (learner: "go as per industry standards"): option A, booking facade
      `SeatInventory` called inside the catalog's transaction (`MANDATORY`) -> ADR-009.
      Open for P1-T7: booking needs show facts without a booking -> catalog cycle.
- [x] Step 2 CARD: `jpa-entity-lifecycle.md` and `batch-inserts.md` section 1.
- [x] 4a tests first (Claude, 2026-12-14): `catalog/VenueIntegrationTest` (16: create with
      sections + DB rows, ADMIN may create, client id ignored, anonymous list; 400 blank name,
      bad timezone, no sections, rows/seats 0 with nested field paths, duplicate section name,
      unknown tier; 403 USER, 401 anonymous; V6 constraints: rows > 0, tier CHECK, UNIQUE
      (venue_id, name), same name in another venue OK, FK). Matrix + LIST_VENUES (200 x4) and
      CREATE_VENUE (401/403/201/201). Flyway expects 1-6. Base helper `tokenWithRoles(...)`.
      Test-compile OK.
- [x] Decision (learner: "what do you suggest, as per industry standards"): GET /venues returns
      the 7.2 envelope `{items, nextCursor: null}` now, real keyset later -> ADR-010, notes Q5.
      Test updated + 1 new envelope test (venue tests now 18).
- [x] 4a red run (learner, 2026-12-14; first try had Docker off, notes Q3): 46 run, 25 red
      (19 failures + 6 errors) = venue 17/17, matrix 7 new rows, Flyway. All 21 old matrix
      rows green. Matches the prediction (Claude miscounted the venue tests as 16).
- [ ] 4a build (learner): V6 -> entities (+ `VenueTest` unit test first) -> service ->
      controller + DTOs -> security rule.
  - [ ] Step 1 V6 `venues` + `venue_sections` (learner wrote a, b; Claude filled/fixed c-h on
        request, notes Q4: missing REFERENCES, UNIQUE (id, venue_id) -> (venue_id, name)).
        Run (learner, 2026-12-14): Flyway + 5 DB-constraint tests → Tests run: 6, Failures: 0,
        Errors: 0, BUILD SUCCESS. **Step 1 done.**
  - [x] Step 2 entities. Tests first (Claude): `catalog/internal/domain/VenueTest` (9 plain unit
        tests: id + timestamps at create, both sides linked on add/remove, unmodifiable list,
        capacity 260, duplicate name and rows/seats <= 0 rejected, equals by id).
        `PriceTier`, `VenueSection`, `Venue` typed by the learner; review found
        `@OneToMany(optional = false)` (does not compile), missing mappedBy/cascade/
        orphanRemoval, constructor forgot `priceTier`; full code given in chat on request
        (2026-12-15), learner typed it. Hibernate 7.4 maps `ZoneId` as text natively.
        Runs (learner, 2026-12-15): `VenueTest` Tests run: 9, Failures: 0, Errors: 0;
        Flyway + DB constraints Tests run: 6, Failures: 0, Errors: 0 (`ddl-auto: validate`
        accepts the entities). **Step 2 done.**
  - [x] Step 3 `VenueRepository` + `VenueService` (command/view records, fetch join for the
        list). Explained + skeleton given 2026-12-15. Learner typed the repository and
        `CreateVenueCommand` (correct); found the step confusing and asked Claude to write the
        rest: `VenueView` blanks filled, `VenueService` written. Check (Claude, 2026-12-15):
        compiles, `VenueTest` 9/9, `ModuleBoundaryTest` 2/2, 0 Checkstyle violations.
        Detailed revision notes: notes Q7 (flow, file by file, entity states, 4 check questions).
        **Step 3 done.**
  - [ ] Step 4 controller + request DTOs (Bean Validation, nested @Valid, unique section names,
        timezone check) + security rule (GET public, POST ORGANIZER/ADMIN). Turns the 18
        HTTP venue tests + 7 matrix rows green.
    - [x] Pieces 1-3 (2026-12-17): learner typed `ValidTimezone` (a, b correct; Claude fixed
          `groups default` → `groups() default`); Claude created/filled `UniqueSectionNames`
          and `CreateVenueRequest` on request. Compiles, `VenueTest` 9/9, Checkstyle 0.
          Detailed notes Q9 (custom constraint anatomy, @AssertTrue vs annotation, 3 layers).
    - [x] Pieces 4-6 (2026-12-20): learner typed `VenuePageResponse` (correct),
          `VenueController`, `SecurityConfig`; Claude fixed on request (notes Q10.1): role
          ADMIN only → ORGANIZER+ADMIN, `@Validated` → `@Valid`, class-name case, blanks, GET
          matcher placed before the auth matchers' `.permitAll()`. Check without Docker:
          compiles, unit + architecture tests 15/15, Checkstyle 0. Detailed notes Q10.
    - [x] Full verify (learner, 2026-12-20): surefire reports 188 run, 0 failures, 0 errors
          (VenueIntegrationTest 18/18, RoleMatrixIntegrationTest 28/28). Commit 52c1050
          (learner). **Part 4a done.**
- [x] Diagrams (2026-12-21, learner's request): `docs/diagrams/data-model.html` (ER of V1-V6,
      entity class diagram, catalog layer diagram, planned P1-T4 tables, changelog). Kept up
      to date after every part that changes tables, entities or relationships.
- [ ] 4b events: V7 `events`; create/update (ORGANIZER owner or ADMIN, If-Match +
      `@Version`); state machine DRAFT -> PUBLISHED -> CANCELLED (illegal → domain exception,
      unit-tested); matrix rows + IDOR test (ADR-008: organizer A edits B's event → 404).
  - [x] EXPLAIN + 2 check questions (2026-12-21): Q1 partial (missing "lost update" and
        reload-and-retry → review queue), Q2 correct. Notes Q12.
  - [x] Decision (learner: "industry standard"): ADR-011, stale If-Match 412 CONFLICT_VERSION,
        missing If-Match 428 PRECONDITION_REQUIRED, illegal state 409 EVENT_STATE_INVALID.
        No new card: state machine and optimistic locking cards come in P1-T7/T8 (SPEC).
  - [x] Tests first (Claude, 2026-12-21): `EventTest` (12 unit), `EventIntegrationTest` (26
        HTTP), `EventOptimisticLockIntegrationTest` (2, @Version + dirty checking), matrix +16
        rows, Flyway 1-7. Do not compile until the domain classes exist. Notes Q13.
  - [x] Build 1 (learner): V7 + `EventStatus`, `EventCategory`, `IllegalEventStateException`,
        `Event`, `EventRepository` → `EventTest` 12/12. Red run 2026-12-21: 74 run, 39 failed
        (EventIntegrationTest 27/27 and 12 new matrix rows fail: no controller yet; lock 2/2,
        Flyway 1/1 pass). Notes Q14; questions Q15 (organizer_id), Q16 (venue/event/show).
  - [x] Build 2: service (ownership, If-Match, exception translation) + exceptions + handler.
        2a full code (Caller, EventDetailsCommand, EventView, 4 exceptions, 412 handler);
        2b EventService blanks (learner typed; all correct, only formatting). Check 2026-12-21:
        EventTest 12, ModuleRulesTest 4, ModuleBoundaryTest 2 → 18/18; Checkstyle 0. Notes Q17, Q18.
  - [x] Build 3: request DTO, controller (ETag, If-Match). No SecurityConfig change needed
        (all event writes are authenticated). 3a `EventRequest` full code; 3b `EventController`
        blanks (learner, all correct). Notes Q19-Q21. Learner `./mvnw verify` 2026-12-22:
        BUILD SUCCESS; surefire reports 245 run, 0 failures, 0 errors (EventIntegrationTest 27/27,
        EventOptimisticLock 2/2, RoleMatrix 44/44, Venue 18/18); Checkstyle 0.
        Diagrams updated (events built, Event classes, events layer diagram).
  - [x] Commit 4b (learner): d79e15a. **Part 4b done.**
- [ ] 4c shows + `show_pricing` + all `show_seats` (via booking `SeatInventory`, ADR-009) in one
      transaction; seat count = sections x rows x seats; 5,000 seats < 1 s.
  - [x] EXPLAIN + 2 check questions (2026-12-22): both correct (add-ons in notes Q23). Notes Q22.
  - [x] Decisions (learner: "go with recommendations"): ADR-012 (rules for times/prices/state,
        VENUE_NOT_FOUND 400, GET shows → P1-T5, batching settings on).
  - [x] Tests first (Claude, 2026-12-22): ShowTest 14, EventTest +2, RowLabelsTest 10,
        SeatInventoryIntegrationTest 5, ShowIntegrationTest 24 (incl. 5,000 seats < 1 s),
        ShowCreationRollbackIntegrationTest 1, matrix +4 (SCHEDULE_SHOW), Flyway 1-9. Notes Q23.
        Do not compile until the classes exist.
  - [x] Build 1 (learner, full code given 2026-12-23): domain + migrations (V8, V9, Show,
        ShowPrice, ShowStatus, InvalidShowException, Event.ensureAcceptsShows, RowLabels) plus
        booking API SeatBlock + SeatInventory (tests import them). Check 2026-12-26 (Claude):
        all typed correctly, formatting only; ShowTest 14, EventTest 14, RowLabelsTest 10,
        ModuleRules 4, ModuleBoundary 2 → 44/44; Checkstyle 0. Notes Q24.
  - [x] Red run (learner, 2026-12-26): 30 run, 23 failures, 5 errors. Flyway 1/1 ✅ (V8/V9 apply
        and Hibernate validate accepts Show + ShowPrice). ShowIntegrationTest 1/24 (only the FK
        test; others 404: no controller). SeatInventoryIntegrationTest 0/5 (no SeatInventory bean,
        so the field injection fails for every test). My prediction (5 + 2 green) was wrong:
        the 403 test needs the controller's @PreAuthorize, 3 constraint tests create a show via
        HTTP first, and a failed @Autowired field breaks the whole test class.
  - [x] Build 2 (full code given 2026-12-26): SeatStatus, ShowSeat, JpaSeatInventory
        (MANDATORY, persist not save → no SELECT per seat, flush at end) + batching in
        application.yml. No ShowSeatRepository yet (nothing reads seats before P1-T6). Notes Q25.
        Learner typed all correctly. Check (Claude): SeatInventoryIntegrationTest 5/5, ShowTest 14,
        RowLabelsTest 10, Flyway 1, ModuleBoundary 2 → 32/32. JpaSeatInventory explained: Q26.
  - [x] Build 3 (full code given 2026-12-26): ShowRepository, ScheduleShowCommand, ShowView,
        VenueNotFoundException, ShowRequestInvalidException, ShowService, ScheduleShowRequest,
        Callers (shared Caller-from-JWT, EventController refactored to use it), ShowController.
        Notes Q27. Fixed on check: `venuwId` typo in ScheduleShowCommand; EventController refactor
        to `Callers.of` was not done yet (done by Claude). `./mvnw verify` (Claude) 2026-12-26:
        BUILD SUCCESS, 304 run, 0 failures (ShowIntegrationTest 24/24 incl. 5,000 seats < 1 s,
        rollback 1/1, SeatInventory 5/5, RoleMatrix 48/48); Checkstyle 0. Diagrams updated.
  - [x] Commit 4c: 643d225 (made by Claude at the learner's request, 2026-12-26). **Part 4c done.**
- [ ] 4d break-it + wrap-up.
  - [x] Drill test written (Claude, 2026-12-26): `booking/SeatBatchingDrillTest`, skipped unless
        `-Ddrill=true`; 10,000 seats, prints time + Hibernate prepared-statement count. Notes Q28.
  - [x] Learner drill 2026-12-26 (no prediction written): A off 10,763 ms / 10,000 statements
        prepared; B on (50, order_inserts, reWrite) 1,537 ms / 1 statement prepared → 7x.
        Explained in notes Q28.5 (round trips vs per-row work; my "~200 prepared" guess was wrong:
        one statement is prepared once and reused for every batch).
  - [x] Commits: 4c 643d225, drill 4110203 (Claude, at the learner's request).
  - [x] Cards drafted by Claude 2026-12-26 (learner chose "draft, I review"): `batch-inserts`
        sections 2-7 and `jpa-entity-lifecycle` sections 2-7 (section 1 corrected: cascade ALL,
        EventService.update, show prices as value objects). Learner: "cards OK" (2026-12-26).
  - [x] Quiz (6 questions, 2026-12-26): learner asked Claude to answer; model answers in notes
        Q29.1; all 6 added to docs/review-queue.md to re-answer from memory.
  - [x] README (Claude, 2026-12-26): status line, P1-T4 feature row, Catalog API table,
        Measured results (drill + 5,000-seat test, with hardware), diagram link, what's next.
  - [x] Docs commit 6ffd1ca; branch pushed with git push (RAJESH2132 remote), 2026-12-26.
  - [x] PR #8 phase1/catalog-write → main, squash-merged as 71ace60 (2026-12-26). **P1-T4 done.**

Side work (outside the repo): React test client `C:\Users\fastp\Personal\client-ticketing`
(Vite + React + TS, port 5173, proxy /api → :8080). Email login, refresh and Google via the mock
verified in the browser on 2026-12-13. Not SPEC P1-T11 (that stays `frontend/` in the repo).

### Next, in order

1. (done) P0-T5 PR #4 squash-merged as 1f0d05e; merge was blocked while `build` ran (ruleset works).
2. (done) P1-T1 PR #5 (9e6fa73), P1-T2 PR #6 (71b9454), P1-T3 PR #7 (91a9eaf).
3. Now: P1-T4 (see the section above). ADR-008: events join the role matrix + a two-user IDOR test.
4. Learner: re-answer the review-queue questions (P1-T2 rows + 7 new P1-T3 rows) in a day or two.

### Resume prompt

"Read docs/progress.md and the current phase in section 8 of SPEC.md. Summarize where we
are and continue with the next task."

## P1-T5 Catalog read side and the N+1 drill

Plan (4 parts, proposed 2026-12-26):
- 5a search + detail: V10 `search_vector` (generated, GIN) + `events (status, category)` index;
  `GET /events/{id}` public with ETag / 304; who may see DRAFT events.
- 5b N+1 drill first (venues list with plain lazy loading → count queries; a deliberate
  `LazyInitializationException`), then `GET /events`: filters q, city, category, from, to; keyset
  cursor; DTO projection; query-count assertions; stability under inserts.
- 5c `GET /events/{id}/shows` (deferred by ADR-012); seed ~2,000 events + 5,000 shows; EXPLAIN
  before/after each index.
- 5d cards lazy-vs-eager, n-plus-one, keyset-pagination, indexing-basics; quiz; README; PR.

Status:
- [x] Step 1 EXPLAIN (2026-12-26): notes p1-t5 Q1; both check answers correct (add-ons in Q1.8).
- [x] 5a decisions (learner: "go with recommendations"): ADR-013. Notes Q2.
- [x] 5a tests first (Claude, 2026-12-26): EventReadIntegrationTest 14, matrix +4 (GET_EVENT),
      Flyway 1-10. Compile OK (HTTP only).
- [x] 5a build (learner): V10, SecurityConfig permitAll GET /api/v1/events/*, read service +
      controller (ETag/304, optional caller). Full code given 2026-12-26; notes Q3 (short) and Q4 (line by line,
      learner did not know most parts). Learner run 2026-12-26: EventRead 14, Event 27,
      RoleMatrix 52, Flyway 1 → 94/94 green.
- [x] 5a full verify (learner): 323 run, 1 flaky failure (5,000-seat show 1,049 ms > 1 s, load,
      not 5a). 5a committed by learner: b821c97.
- [x] ADR-014 (learner: "assert batching, not time"): ShowIntegrationTest now asserts < 50
      prepared statements instead of < 1 s; proven red with batch_size=0, green normally (24/24).
      README + batch-inserts card updated. Notes Q5. Committed by learner.
- [x] 5b step 1 N+1 drill (learner, 2026-12-26): prediction naive 6/21/51, fetch join 1: exact.
      Run 1: naive 6/21/51, fetch join 1/1/1, LazyInitializationException (no session).
      Run 2 default_batch_fetch_size=50: naive 2/2/2. Notes Q6.
- [x] 5b step 2 decisions (learner: "go with recommendations"): ADR-015. Notes Q7.
- [x] 5b tests first (Claude, 2026-12-26): EventListIntegrationTest 26, matrix +4 (LIST_EVENTS).
      Compile OK (HTTP + SQL only).
- [x] 5b build: full code given in chat (2026-12-26). Claude verified it first: list 26/26, detail 14/14,
      matrix 56/56, full verify 355 run 0 failures, Checkstyle 0; then removed it. Learner types it.
      Notes Q8 (line by line).
      Learner typed it (2026-12-27): 11 files identical to the verified version; targeted run
      96/96 (list 26, detail 14, matrix 56), Checkstyle 0. Full clean verify (learner):
      355 run, 0 failures, 0 errors, 3 skipped (drills), Checkstyle 0, BUILD SUCCESS.
      Committed by learner: 8fb7e3b.
- [x] 5c decisions (learner: "go with recommendations"): ADR-016. Check answers by Claude, notes Q9.
- [x] 5c tests first (Claude, 2026-12-27): EventShowsIntegrationTest 25 (red: 405), matrix +4
      (LIST_SHOWS), QueryCounter helper (EventList + ShowIntegration refactored, still green).
- [x] 5c build: full code given in chat (2026-12-27). Claude verified first: shows 25/25, detail 14/14,
      matrix 60/60; full verify 384 run, 0 failures, Checkstyle 0; then removed it. Notes Q10.
- [x] 5c build typed by learner: 2 fixes by Claude (wrong imports in EventShowItem, catch Exception in
      ShowCursor; notes 10.9). Full clean verify (learner): 384 run, 0 failures, 3 skipped, Checkstyle 0.
- [x] 5c seed + EXPLAIN scripts (Claude, 2026-12-28): scripts/seed/catalog-seed.sql,
      explain-catalog.sql; tested in a throwaway container (seed twice, 11 plans). VIP push-down bug
      found and fixed. Notes Q11.
- [x] 5c EXPLAIN drill (learner, 2026-12-28; no predictions written): list query 1,771 → 12.7 ms
      (145,930 → 7,216 pages) with ix_shows_event_starts; status/category index only helps rare
      values; venues(city) NOT added (1 page, trial index ignored). GIN not used after the seed:
      pending list; VACUUM fixed it (learner ran the experiment) → seed now VACUUM ANALYZE
      (Claude re-tested). Notes Q12. Results go into the indexing-basics card in 5d.
- [x] 5c commit (learner): 1c362e7.
- [x] 5d cards by Claude (2026-12-28): lazy-vs-eager, n-plus-one, keyset-pagination,
      indexing-basics (all 7 sections, evidence from the drills); accepted with "complete everything".
- [x] 5d quiz: 3 questions answered by Claude on request (notes Q13); 3 rows in review-queue.
- [x] 5d README (feature row, Catalog API GET rows, read-side measured results), diagram (V10
      search_vector built, catalog index decisions, read-side layer diagram, changelog), playbook index.
- [x] P1-T5 DONE (2026-12-28). PR #9 squash-merged into main as 4c25c1d.

  **P1-T5 summary (5 lines)**
  1. Public reads: event detail (ETag/304), event list (full-text, filters, keyset cursor), shows of an event.
  2. Every list is a DTO projection with a constant, asserted statement count (1 and 3) via QueryCounter.
  3. N+1 reproduced on purpose (51 → 1); LazyInitializationException shown with OSIV off.
  4. EXPLAIN drill on seeded data: the shows index makes the list 139x faster; venues(city) not added;
     GIN pending list found and fixed (seed ends with VACUUM ANALYZE).
  5. ADR-013 to ADR-016; cards lazy-vs-eager, n-plus-one, keyset-pagination, indexing-basics.

  **Next task proposed:** P1-T6 Seat map (GET /shows/{id}/seats, covering-index projection, ETag).
- [x] 5d: cards lazy-vs-eager, n-plus-one, keyset-pagination, indexing-basics; quiz; README;
      diagram (V10 search_vector, read-side layers); PR.

## P1-T6 Seat map (CURRENT, branch `phase1/seat-map`, started 2026-12-28)

Notes: `docs/notes/p1-t6-seat-map.md`. ADR-017.

- [x] EXPLAIN (one query + grouping in Java, projection, covering index, show-level version ETag,
      row-label sort trap); check questions answered (notes Q1, Q2).
- [x] Decisions: `show_seat_maps` version table owned by booking; controller in catalog, booking
      read facade `SeatMapReader` (no module cycle); covering index decided by EXPLAIN (ADR-017).
- [x] Tests first (red, right reasons; notes Q4): grouping and order (incl. AA after Z), 404 rules, ETag/304 skips the seat query,
      statement count 3 (200) / 2 (304) for a 5,000-seat show, status accuracy after a seat change.
- [x] Build (verify green 2026-12-29: 407, 0 failures; notes Q5, Q6): V11 (`show_seat_maps` + back-fill + covering index), `SeatMapReader` + JPA impl,
      catalog `SeatMapQueryService`, `GET /api/v1/shows/{id}/seats`, SecurityConfig.
- [x] EXPLAIN drill (notes Q8): covering index kept, 103 vs 2,910 pages. Break it + with and without the covering index (Heap Fetches, VACUUM).
- [x] Card `seat-map-query` (learner OK 2026-12-29). [x] Quiz (answered by Claude on request, notes Q9).
- [x] README (status, feature row, API row, seat-map measured results, ADR list, next) and diagram
      (V11 show_seat_maps + covering index, ShowSeatMap, seat-map index table, cross-module seat-map diagram, changelog).
- [ ] PR.
