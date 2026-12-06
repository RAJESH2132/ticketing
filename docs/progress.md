# Progress

## Current: Phase 0, P0-T3 DONE 2026-12-06 (PR #2, squash-merged as e70ee84); P0-T4 CI next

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

### Next, in order

1. P0-T4 CI (GitHub Actions), on branch `phase0/ci` with a PR (only when the learner says so).
2. Learner: self-checks in both guides; re-answer the review-queue questions in a day or two.

### Resume prompt

"Read docs/progress.md and the current phase in section 8 of SPEC.md. Summarize where we
are and continue with the next task."
