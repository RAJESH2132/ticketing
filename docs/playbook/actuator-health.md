# Actuator Health and Endpoint Exposure

## 1. What and Why

- Spring Boot Actuator adds operational endpoints under `/actuator`. Load balancers, Docker
  and Kubernetes call `/actuator/health` to decide whether the app is alive and ready for
  traffic, the same "running vs healthy" idea as for containers.
- Other endpoints are dangerous in public: `/env` and `/configprops` show every setting,
  `/heapdump` contains passwords and tokens in memory, `/beans` and `/mappings` map the app's
  internals for an attacker.
- Secure by default: the base `application.yml` exposes only `health`, without details. The
  `local` profile opens more endpoints and shows details for debugging; `prod` keeps the safe
  defaults.
- A startup test boots the app under `prod` and proves that only `/actuator/health` answers,
  with no details, and that every sensitive endpoint returns 404. The security rule is a test,
  not a hope.
- Production settings with no safe default (database URL, credentials) come from environment
  variables with no fallback, so a missing one stops startup with a message naming it.

## 5. How To Check

### 5a. Evidence (2026-12-05)

- `ProdProfileTest` (real app, `prod` profile, random port, Testcontainers Postgres, dummy
  secrets): `/actuator/health` → 200 `{"status":"UP"}` without details; `/env`, `/configprops`,
  `/beans`, `/mappings`, `/heapdump`, `/flyway` → 404 each.
- The "missing `DB_URL`" test first failed with the wrong message:
  `'url' must start with "jdbc"`. Spring Boot keeps an unresolved `${DB_URL}` as literal text
  when binding. Fixed with `RequiredProdSecrets` (prod only, runs before any bean):
  `Missing required environment variables for the prod profile: [DB_URL, DB_USERNAME, DB_PASSWORD]`.
- `./mvnw verify`: `Tests run: 22, Failures: 0`, 0 Checkstyle violations, BUILD SUCCESS.
- Manual, same jar as production would run (2026-12-05):
  - `--spring.profiles.active=prod` with no variables → refused to start:
    `Missing required environment variables for the prod profile: [DB_URL, DB_USERNAME, DB_PASSWORD]`.
  - With `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` set as environment variables in the terminal
    (standing in for the platform): started and kept running on port 8080;
    `http://localhost:8080/actuator/health` → `{"status":"UP"}`, no details;
    `http://localhost:8080/actuator/env` → 404.
