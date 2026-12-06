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
