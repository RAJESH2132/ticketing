# CI with GitHub Actions

## 1. What and Why

- Every push and pull request runs `.github/workflows/ci.yml` on a fresh GitHub-hosted Linux
  runner: checkout, JDK 21, `./mvnw verify` (all tests including Testcontainers, Spotless,
  Checkstyle, enforcer, ArchUnit) and gitleaks. The result is a green or red check on the
  commit and the PR.
- A fresh machine has none of the laptop's state (`.env`, `target/`, local Maven cache, running
  Compose, uncommitted files), so green in CI means the project builds from a clean clone.
- Local checks give fast feedback but can be skipped or missing; CI is the enforcement nobody
  can bypass.
- Branch protection makes a green CI build a requirement for merging into `main`, so `main`
  stays releasable. A red `main` is fixed before anything else (SPEC 10).
- Tools are pinned like everything else: action versions, JDK 21, and gitleaks by version
  and SHA-256 checksum.

## 2. Minimal How

```
.github/workflows/ci.yml
  on: push to main, every pull_request
  permissions: contents: read
  job build (ubuntu-latest, 15 min timeout):
    actions/checkout@v7 (fetch-depth 0) → actions/setup-java@v6 (temurin 21, cache maven)
    → ./mvnw -B verify → gitleaks 8.30.1 (sha256-verified) git --redact
GitHub ruleset "main": PR required, status check "build" required + up to date, no force push
```

## 3. How It Breaks

- **CI reports but doesn't block** until a rule requires the check (seen in the drill).
- **Merge skew:** two PRs green alone, red together. Prevented by "up to date before merging".
- **Floating versions** (`@v7`, `ubuntu-latest`) change under you; a compromised action runs
  with the job's token.
- **Flaky tests** (time, order, network) make red meaningless, and people start ignoring it.
- **Local-only state** makes "works on my machine" pass locally and fail in CI (or the reverse).
- **No timeout:** a hung container burns runner minutes for hours.

## 4. How To Handle

- Required `build` check + up-to-date branches + PR-only `main`; a red `main` is fixed first.
- Pin action versions (strictest: full commit SHA) and verify downloaded tools by checksum;
  least-privilege `permissions`.
- Fix or quarantine flaky tests immediately; never "just re-run until green".
- Keep the pipeline fast (Maven cache; under about 10 minutes, SPEC 10).

## 5. How To Check

### 5a. Evidence (2026-12-06, PR #3, as reported by the learner)

- Before pushing: `mvnw` is executable in git (`100755`); local gitleaks over the full history
  (11 commits) and the new files → `no leaks found`.
- First run on PR #3: green (checkout, JDK 21, `./mvnw -B verify`, gitleaks).
- Drill (SPEC P0-T4 accept: "failing test turns the build red"): changed
  `isEqualTo(6)` to `isEqualTo(7)` in `BookingPropertiesTest`, pushed → the
  **"Build, test and quality gates"** step failed; the gitleaks step was skipped (a job stops at
  the first failing step). `git revert` + push → green again.
- Finding: **the PR could still be merged while CI was red or running.** CI reports but doesn't
  block until branch protection requires the check. Free GitHub plans can't enforce branch
  protection on private repos.
- PR #3 squash-merged as `2fd0d41`; the `push` to `main` run is green.
- PR #4 (2026-12-06, learner): merging was **blocked** while the required `build` check ran,
  and allowed only once it was green. The ruleset works.
- Repo made public (2026-12-06) so branch protection is enforceable on the free plan.
  Ruleset `main` (learner): restrict deletions, block force pushes, require a pull request
  (0 approvals, solo), require status check `build` + branches up to date before merging; no
  bypass. Settings: squash merging only.

## 6. Trade-offs

- **GitHub Actions vs Jenkins/GitLab CI:** zero setup and free for public repos, tied to GitHub.
- **One job vs several parallel jobs:** simpler logs and one cache now; split (unit vs
  integration vs security) when the pipeline gets slow.
- **Major-version tags vs commit SHAs for actions:** tags get fixes automatically but can move;
  SHAs are immutable but need an update bot (Dependabot).
- **0 required approvals:** realistic for a solo project; teams require at least one reviewer.

## 7. Interview Line

**30 seconds:** "Every PR and every merge to main runs GitHub Actions on a fresh runner: pinned
JDK 21, `./mvnw verify` with all tests including Testcontainers and the quality gates, and a
checksum-verified gitleaks scan. A ruleset makes the `build` check required and branches up to
date before merging, so main can't go red from a merge."

**3 minutes:** add (1) why CI catches what laptops don't (no `.env`, no `target/`, uncommitted
files); (2) the drill: red build step, gitleaks skipped, and merging still possible until the rule
existed; (3) supply chain: pinned actions, verified tool checksum, read-only token; (4) merge
skew and "up to date before merging"; (5) why flaky tests destroy trust in CI.
