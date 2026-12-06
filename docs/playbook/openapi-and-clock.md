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
