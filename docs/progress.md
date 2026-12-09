# Progress

## Current: Phase 1, P1-T1 Local authentication: 1a, 1b done; 1c built and green (commit next); then 1d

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
  - [ ] Commit, push, PR (learner)

### Next, in order

1. (done) P0-T5 PR #4 squash-merged as 1f0d05e; merge was blocked while `build` ran (ruleset works).
2. Phase 1: start P1-T1 Local authentication on branch `phase1/local-auth`, only when the learner says so.
3. Learner: self-checks in both guides; re-answer the review-queue questions in a day or two.

### Resume prompt

"Read docs/progress.md and the current phase in section 8 of SPEC.md. Summarize where we
are and continue with the next task."
