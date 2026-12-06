# OpenAPI Documentation and the Clock Bean

## 1. What and Why

- springdoc generates an OpenAPI description (`/v3/api-docs`) from the controllers and serves
  Swagger UI (`/swagger-ui.html`), so API docs come from the code and can't drift from it.
- Swagger UI is switched off by default and on only in `local`: on a laptop it's live docs
  with "try it out"; in production it's a map of the API for attackers. The prod startup test
  proves both URLs return 404.
- The app never calls `Instant.now()` directly: it asks an injected `java.time.Clock`. The
  application clock is `Clock.systemUTC()`, so the server's time zone never leaks into data.
- Tests replace the clock with a fixed one, so time-based rules (a hold expires after 10
  minutes) are checked exactly, instead of by sleeping or by luck near the boundary.

## 2. Minimal How

```xml
<!-- root pom.xml: not in the Spring Boot BOM, pinned by us (ADR-001) -->
<springdoc.version>3.2.1</springdoc.version>
<!-- dependencyManagement: org.springdoc:springdoc-openapi-starter-webmvc-ui:${springdoc.version} -->
<!-- app pom.xml: springdoc-openapi-starter-webmvc-ui, no version -->
```
```yaml
# application.yml: off for everyone        # application-local.yml: on
springdoc:                                  springdoc:
  api-docs:                                   api-docs:
    enabled: false                              enabled: true
  swagger-ui:                                 swagger-ui:
    enabled: false                              enabled: true
```
```java
@Configuration(proxyBeanMethods = false)
class ClockConfig {
  @Bean
  @Profile("!test")
  Clock clock() {
    return Clock.systemUTC();
  }
}
// src/test/java: FixedClockTestConfig, @Profile("test"), Clock.fixed(2030-01-01T10:00:00Z, UTC)
```
- Local: `http://localhost:8080/swagger-ui.html`, raw JSON at `/v3/api-docs`.
- Code uses `Instant.now(clock)`, never `Instant.now()`.

## 3. How It Breaks

- **Swagger left on in prod:** a full API map and a "try it out" button for attackers.
- **Docs drift:** hand-written API docs go stale; generated docs only reflect what the code
  declares (missing descriptions, wrong examples still possible).
- **`Instant.now()` inside business code:** time-based rules become untestable (sleeping) or
  flaky near the boundary.
- **Server time zone leaking:** `LocalDateTime.now()` uses the server's zone; data differs
  between machines.
- **Two `Clock` beans** in one profile: startup fails ("found 2").

## 4. How To Handle

- springdoc off by default, on only in `local`; a prod test asserts 404 for both URLs.
- Inject `Clock`; UTC everywhere; time zones only for display.
- Unit tests pass `Clock.fixed(...)` / `Clock.offset(...)` directly; Spring tests under `test`
  get the frozen clock.
- Exactly one `Clock` per profile via `@Profile("!test")` / `@Profile("test")`.
- Phase 2: an OpenAPI diff in CI flags breaking API changes.

## 5. How To Check

### 5a. Evidence (2026-12-06)

- Red first: `ProdProfileTest.should_useRealUtcClock_when_profileIsProd` →
  `No qualifying bean of type 'java.time.Clock' available`. Green after `ClockConfig`
  (learner): `./mvnw verify` → `Tests run: 33, Failures: 0`, BUILD SUCCESS.
- `TicketingApplicationTest` (`test`): clock zone UTC, `Instant.now(clock)` =
  `2030-01-01T10:00:00Z` (`FixedClockTestConfig`). `ProdProfileTest` (`prod`): real UTC clock,
  `/swagger-ui.html` and `/v3/api-docs` → 404.
- Manual, `local` profile: `http://localhost:8080/swagger-ui.html` loads and shows
  "No operations defined in spec!": springdoc works, but there are no controllers yet (Phase 1
  adds them). Actuator endpoints aren't listed: springdoc leaves them out by default.

## 6. Trade-offs

- **Code-first (springdoc) vs design-first (write OpenAPI, generate code):** code-first never
  drifts and needs no extra step; design-first lets clients start before the server exists and
  forces API design up front.
- **Swagger only locally:** safe, but staging testers need another way (a protected staging
  profile, or the exported JSON).
- **Injected `Clock` vs `Instant.now()`:** one extra constructor parameter in every time-aware
  class, in exchange for exact, fast tests.
- **A frozen clock in Spring tests** makes runs repeatable but hides bugs that only appear with
  real time passing; tests that need movement use `Clock.offset` explicitly.

## 7. Interview Line

**30 seconds:** "API docs are generated from the controllers by springdoc and exposed only in
the local profile; a prod startup test proves they return 404. Business code never calls
`Instant.now()`: it injects a `java.time.Clock`, the real UTC clock in production and a fixed one
in tests, so rules like 'a hold expires after 10 minutes' are tested exactly."

**3 minutes:** add (1) why a library not in the Spring Boot BOM is pinned in the parent and
recorded in ADR-001; (2) secure by default (off in `application.yml`, on in `local`); (3) why
UTC and where time zones belong; (4) the `!test` / `test` profile pair that guarantees one clock;
(5) code-first vs design-first API docs.
