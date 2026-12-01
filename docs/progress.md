# Progress

## Current: Phase 0, P0-T1 Repo and build (DONE 2026-12-01); P0-T2 not started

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

### Next, in order

1. Commit this progress update; create the GitHub repo (RAJESH2132) and push (needed for P0-T4 CI).
2. Learner: self-checks in both guides; re-answer the review-queue questions in a day or two.
3. Then P0-T2 Local infrastructure (only when the learner says so).

### Resume prompt

"Read docs/progress.md and the current phase in section 8 of SPEC.md. Summarize where we
are and continue with the next task."
