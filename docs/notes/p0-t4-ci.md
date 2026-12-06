# P0-T4 CI: questions and answers

Every question asked during P0-T4, with the answer. Newest at the bottom.

## Q1. Check question: the pre-commit hook already runs gitleaks. Why run it again in CI?

**Learner:** "So that if we or our teammates forgot to check locally, it's found in CI." ✔
- The hook can be **bypassed** (`git commit --no-verify`) or **missing** (new laptop: no
  gitleaks installed, `core.hooksPath` not set). CI runs on GitHub's side; nobody can skip it.
- CI scans every commit in the push, including ones made without the hook (GitHub web editor,
  rebases, other machines).
- Rule: **local checks are for fast feedback; CI is the enforcement.**

## Q2. Check question: why does a fresh-machine CI build catch what a local `verify` doesn't?

**Learner:** "The `.env` file, the `target` folder, Java 17... CI won't have them, so when it
runs there, it runs everywhere." ✔ Correct. Concrete cases from this project:
| Only on the laptop | What could go wrong |
| --- | --- |
| `.env` (git-ignored) | a test that secretly used the `local` profile would pass locally and fail in CI |
| `target/` | stale `.class` files of deleted code (P0-T1 Drill 1) could make a test pass locally |
| `~/.m2/repository` | a dependency installed by hand once would be "found" locally but not in CI |
| a running Compose stack | a test relying on your dev Postgres instead of Testcontainers |
| JDK 17 / `JAVA_HOME` quirks, Windows line endings | differences hidden by your machine's setup |
| uncommitted / unstaged files | the most common one: "works for me" because the file was never committed |

CI is the automated version of the P0-T1 acceptance check ("`verify` passes on a clean clone").

## Q3. `.github/workflows/ci.yml`, line by line

### The big picture first [MUST]

```
you push / open a PR
        │
GitHub reads .github/workflows/*.yml ──► "on:" matches? ──► start a fresh Linux VM (runner)
        │
job "build" runs its steps in order, top to bottom; any failing step stops the job
        │
✔ green / ✘ red appears on the commit and the PR (and blocks merging, with branch protection)
```
- **Workflow** = one YAML file in `.github/workflows/`. GitHub finds it by location; the file
  name doesn't matter.
- **Job** = a set of steps that run on **one** runner. Jobs run in parallel unless they depend
  on each other; we have one.
- **Step** = one command (`run:`) or one ready-made **action** (`uses:`).
- **Runner** = a throwaway virtual machine from GitHub; deleted after the job.

### Section by section

```yaml
name: CI
```
The workflow's display name in the Actions tab and on PR checks.

```yaml
on:
  push:
    branches: [main]
  pull_request:
```
**When it runs (triggers):**
- `push` to `main`: after every merge, so `main` itself is proven green.
- `pull_request`: on every PR (opened, new commits pushed), whatever the target branch.
- Pushes to *other* branches without a PR don't run it, so there are no duplicate runs (a
  branch push that also updates a PR would otherwise run twice).

```yaml
permissions:
  contents: read
```
**Least privilege.** Each run gets a temporary `GITHUB_TOKEN`. By default it can do a lot
(write to the repo, comment on PRs). Our CI only needs to **read** the code, so if a step or a
downloaded tool were ever malicious, it couldn't push code or change releases with that token.

```yaml
jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 15
```
- `build` is our job's ID (any name).
- `runs-on: ubuntu-latest`: GitHub's Linux runner image. It comes with Docker preinstalled,
  which is why **Testcontainers works** in CI.
- `timeout-minutes: 15`: kill the job if it hangs (e.g. a stuck container). The default is 6
  hours, which would burn free minutes. SPEC 10: keep the pipeline under about 10 minutes.

### The steps

**1. Checkout**
```yaml
      - name: Check out the code (full history, for gitleaks)
        uses: actions/checkout@v7
        with:
          fetch-depth: 0
```
- `uses:` runs a published **action**: `actions/checkout` is GitHub's official one; `@v7` pins
  its major version (like pinning a Maven version).
- The runner starts **empty**; this step clones the repo into it.
- `fetch-depth: 0` = full history. The default (1) fetches only the latest commit, and gitleaks
  needs all commits to scan them.

**2. JDK**
```yaml
      - name: Set up JDK 21
        uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: 21
          cache: maven
```
- Installs a JDK and sets `JAVA_HOME`, so the enforcer (`requireJavaVersion [21,)`) and the
  toolchain (`[21,22)`) are both satisfied.
- `distribution: temurin`: Eclipse Temurin (Adoptium), a free, widely used OpenJDK build.
  (On your laptop it's Microsoft's build; both are OpenJDK 21.)
- `cache: maven`: saves `~/.m2/repository` after a run and restores it next time (keyed on the
  `pom.xml` files). The first run downloads every dependency; later runs reuse them, so they're
  much faster.

**3. Build and test**
```yaml
      - name: Build, test and quality gates
        run: ./mvnw -B verify
```
- `run:` executes a shell command (bash on Linux).
- `./mvnw`: the wrapper downloads Maven 3.9.16 and checks its SHA-256, exactly like on your
  laptop. No Maven is installed by us.
- `-B` = **batch mode**: no colours, no progress bars, no interactive prompts; clean logs.
- `verify` = the whole lifecycle: enforcer → compile → 33 tests (Testcontainers starts real
  Postgres 18.7 in the runner's Docker) → fat jar → Spotless → Checkstyle → JaCoCo report.
- If anything fails, Maven exits with a non-zero code, the step is red, and the job stops.

**4. gitleaks**
```yaml
      - name: Scan for secrets (gitleaks 8.30.1, checksum-verified)
        run: |
          curl -sSfLo gitleaks.tar.gz https://github.com/.../gitleaks_8.30.1_linux_x64.tar.gz
          echo "551f6fc8...70eb  gitleaks.tar.gz" | sha256sum -c -
          tar -xzf gitleaks.tar.gz gitleaks
          ./gitleaks git --redact --no-banner -v .
```
- `run: |` = a multi-line script; each line runs in order, and any failing line stops the step.
- `curl -sSfLo`: download quietly (`-s`), still show errors (`-S`), **fail on HTTP errors**
  (`-f`), follow redirects (`-L`), save to the file named after `-o`.
- `sha256sum -c -`: compare the download with the **published checksum** we pinned. A tampered
  or corrupted download fails the build here. Same idea as the Maven wrapper's
  `distributionSha256Sum` (supply-chain protection).
- `tar -xzf ... gitleaks`: unpack only the `gitleaks` program.
- `./gitleaks git ... .`: scan **every commit** in the history for secrets. `--redact` hides
  the secret in the output (so the CI log doesn't leak it again); `-v` lists each finding.
- Same version as your laptop (8.30.1), so local and CI agree.

### Why the order matters
Checkout → JDK → build → gitleaks. gitleaks runs last only because it's independent; a leak
still turns the whole run red. (If we wanted faster feedback on leaks, it could run first.)

### Free usage
Public repos: unlimited minutes on standard runners. Private repos (ours, for now): 2,000
minutes/month free. Our run takes a few minutes, so that's plenty.

**Interview line:** "Every PR and every merge to main runs a GitHub Actions job on a fresh
runner: pinned JDK 21 with a Maven cache, `./mvnw verify` with all tests including
Testcontainers and the quality gates, then a checksum-verified gitleaks scan of the full
history. Minimal token permissions and a timeout; branch protection requires it green."

## Q4. Drill: why could the PR be merged while CI was red or still running?

**Observed (2026-12-06):** after the deliberately failing test, the build step went red, and
the **Merge** button still worked, also while the next run was in progress.

- A workflow only **reports** a status (a "check") on the commit. GitHub doesn't connect that
  check to merging unless a rule says so.
- **Branch protection** (or a ruleset) on `main` with "Require status checks to pass" + the
  `build` check makes GitHub **block** the merge until that check is green.
- **Free plan limit:** branch protection and rulesets are only enforced on **public** repos (or
  with a paid plan). The repo is private, so for now the rule "never merge red" relies on
  discipline. Decision pending: make it public, or keep private and record the rule as an ADR.
- Also seen: when the build step failed, the **gitleaks step was skipped**. A job stops at the
  first failing step (unless a step uses `if: always()`).

## Q5. P0-T4 quiz: learner's answers, grades and model answers (2026-12-06)

**Q1. Workflow, job, step, runner.** ◐ Partial.
- Workflow: "a process that follows steps to finish a build". Roughly ✔. Precisely: **the YAML
  file** in `.github/workflows/`, with the **triggers** (`on:`) and one or more jobs.
- Job: "an action done based on a trigger" ✘. The trigger belongs to the **workflow**. A job is
  **a group of steps that run in order on one runner**; separate jobs can run in parallel on
  different machines.
- Step ✔: one command (`run:`) or one action (`uses:`); the first failing step stops the job.
- Runner ✔: what runs the commands; specifically a **fresh, throwaway VM**, deleted after the job.

**Q2. Why pin `actions/checkout@v7` and verify gitleaks with SHA-256?** ◐ Partial.
- Checksum ✔: proves the download is exactly the published file (not tampered or corrupted).
- Pinning: "package changes" is the right direction; the precise answer: without a pin, **a new
  release enters the build silently, unreviewed**. If it's broken or **compromised**, CI runs it
  with access to the code. Real case: in 2025 the `tj-actions/changed-files` action was
  hijacked, and repos using floating tags ran the malicious version. Pinning also keeps builds
  **reproducible** (ADR-001). Strictest form: pin actions to a full commit SHA.

**Q3. PR green, merged, `main` red the next morning, nobody pushed.** ◐ Partial.
- Learner: "package changes" ✔ (e.g. `ubuntu-latest` gets a new image; a floating tag moves).
- Also: **merge skew**: two PRs each green alone, red together (PR A renames a method, PR B was
  tested before A merged and still calls the old name). Prevented by "require branches to be up
  to date before merging". This is the classic interview answer.
- **Flaky tests**: time- or order-dependent (our JSON logging test before the fix).
- **External outages**: Maven Central, Docker Hub or GitHub down.
