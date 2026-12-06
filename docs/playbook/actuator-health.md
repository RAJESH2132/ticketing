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

## 2. Minimal How

```yaml
# application.yml (every profile): secure by default
management:
  endpoints:
    web:
      exposure:
        include: health
  endpoint:
    health:
      show-details: never
```
```yaml
# application-local.yml: debugging
management:
  endpoints:
    web:
      exposure:
        include: health, info, env, configprops, flyway, mappings
  endpoint:
    health:
      show-details: always
```
- `prod` adds nothing, so it inherits the safe defaults.
- `RequiredProdSecrets` (`@Profile("prod")`, a `BeanFactoryPostProcessor`) checks `DB_URL`,
  `DB_USERNAME`, `DB_PASSWORD` before any bean is created and lists every missing one.
- `ProdProfileTest` boots the real app under `prod` on a random port (Testcontainers Postgres,
  dummy secrets) and calls it over HTTP.

## 3. How It Breaks

- **`include: "*"` left in a shared file** after debugging: `/env`, `/heapdump` public in prod.
- **Details shown:** health output reveals components and versions.
- **Unclear failure on a missing secret:** an unresolved `${DB_URL}` stays literal, and the
  error says `'url' must start with "jdbc"` instead of naming the variable.
- **Health that lies:** "UP" only means the checks configured pass; it doesn't prove the
  schema or the business logic works.
- **One port for app and management:** sensitive endpoints share the public port (prod moves
  them to a separate port behind ADMIN in Phase 2).

## 4. How To Handle

- Expose only `health` by default; open more only in `local`.
- A prod startup test asserts 200 for health without details and 404 for every sensitive
  endpoint; it runs on every build.
- Fail fast and clearly on missing secrets, before any bean.
- Phase 2: management port separate, everything except health behind the ADMIN role,
  liveness/readiness groups.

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

## 6. Trade-offs

- **Secure defaults + open local** is safe but means debugging production needs logs and
  metrics rather than `/env`; that's intended.
- **Testing over real HTTP** (random port) is slower than MockMvc but proves exactly what a
  stranger sees, including the server's 404.
- **`RequiredProdSecrets` list in code** duplicates the names in `application-prod.yml`; the test
  keeps them in sync. A typed `@ConfigurationProperties` record for secrets is an alternative.
- **Health details hidden** makes troubleshooting from outside harder; operators use logs,
  metrics, or details behind authentication (Phase 2).

## 7. Interview Line

**30 seconds:** "Only `/actuator/health` is exposed by default, without details; local opens
more for debugging. A startup test boots the real app with the prod profile and dummy secrets and
proves over HTTP that health is up and env, configprops, heapdump and the API docs return 404.
Missing production secrets stop startup before any bean, naming every missing variable."

**3 minutes:** add (1) why `/env` and `/heapdump` are dangerous; (2) why the rule is a test,
not just YAML; (3) the surprise that unresolved placeholders stay literal during binding, found
by the failure test, fixed with a `BeanFactoryPostProcessor`; (4) running the same jar with
environment variables like a real platform; (5) the Phase 2 plan: separate management port and
ADMIN role.
