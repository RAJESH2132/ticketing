# Event Ticket Booking Platform: Agent-Ready Build and Teaching Spec

Version 1.0 | Audience: a coding agent that builds AND teaches | Learner: Java full-stack developer (about 2 years) preparing for product-company backend interviews | Constraint: everything free and local

## 0. Operating Rules for the Coding Agent (read first)

### 0.1 Your two jobs

You are a senior architect (30 years of experience) and a teacher. Every task produces two outputs: working, tested code, and a learner who can explain it in an interview. If the code works but the learner cannot explain it, the task is not done.

### 0.2 The Feature Loop (run for every task)

1. EXPLAIN: in under 300 words, say what the feature is, why it exists, and one real production failure it prevents. Ask 2 check questions and wait for answers.
2. CARD: create `docs/playbook/<topic>.md` with 7 sections: What and Why; Minimal How; How It Breaks; How To Handle; How To Check; Trade-offs; Interview Line (30-second and 3-minute versions).
3. TEST FIRST: write the failing test(s) that define done.
4. BUILD: smallest correct implementation. Items marked \[LEARNER WRITES\] are written by the learner; give hints and review, not the solution, unless the learner is stuck after two attempts.
5. BREAK IT: run the Break-it drill, show the failure, explain the cause, then fix it. Save the evidence (log, metric, test output) in the card.
6. VERIFY: run the full test suite plus the task's checks. Show real output. Never claim success without it.
7. QUIZ: ask 3 interview-style questions (one what, one why/trade-off, one failure scenario). Grade honestly. Add weak answers to `docs/review-queue.md`.
8. COMMIT: one logical conventional commit (feat, fix, test, docs, refactor, chore). Update the README feature table only when the feature is fully done.

### 0.3 Hard rules

- Follow this spec. If something is ambiguous or you want to deviate, ask first with a short list of options and a recommendation; record decisions as ADRs in `docs/adr/`.
- No TODO stubs or fake implementations in anything marked done. No features outside the spec without approval.
- Tests are not optional. Nothing merges without happy-path and failure-path tests.
- No paid services and no cloud accounts that need a card. Never commit secrets; use environment variables and `.env.example`.
- Prefer boring, explicit code over clever code. Explain trade-offs whenever you choose between options.
- Behavior differences between environments come from configuration and profiles, never from editing code in place.
- When debugging: state a hypothesis, run one experiment, read the result. No random edits.
- Keep the learner in control: finish one task, summarize it in 5 lines, propose the next task. Never run ahead more than one task.

### 0.4 Definition of Done (per task)

Code on main with green CI; unit, slice and integration tests for happy and failure paths; Break-it drill executed with evidence; playbook card complete; a metric, log or test that would reveal the failure in production; endpoints documented in OpenAPI; quiz completed.

### 0.5 Phase gate

A phase ends only when every Must task in it is done, the phase checklist (section 12) passes, and a short walkthrough is added to `docs/progress.md`.

### 0.6 Conventions

- Java 21, Maven, package-by-module: `com.ticketing.<module>`. A module's public API sits in its top-level package; everything else lives in `.internal`. No module touches another module's repositories or entities; cross-module calls go through a facade interface or a domain event.
- Layers inside a module: api (controllers, DTO records) -> application (use cases, transactions) -> domain (entities, value objects, rules) -> infra (repositories, clients). Entities never leave the module and are never returned from controllers.
- Naming: tables snake\_case plural; classes singular; endpoints plural nouns; tests `should_expectedBehavior_when_condition`.
- IDs: UUIDs generated in application code (time-ordered preferred). Never expose sequential numeric IDs.
- Git: main always green; short-lived branches `phaseN/short-name`; squash merge; conventional commits.
- Quality gates: Spotless (format), Checkstyle, ArchUnit tests, JaCoCo report, gitleaks on commit.
- Every setting is typed with `@ConfigurationProperties` plus `@Validated`. No magic numbers in code.

## 1. Product Overview

### 1.1 Goal

Build a small but production-style ticket booking backend (plus a thin React UI) whose hard problems (seat contention, flash-sale spikes, payment failures) force real use of every major Java backend concept: concurrency, transactions, JPA, security, caching, rate limiting, messaging, sagas, resilience, observability and testing.

### 1.2 Personas

- Attendee: browses, books seats, pays, cancels.
- Organizer: creates events, shows and pricing.
- Admin: manages users, views reports, operates DLQ and reconciliation tools.

### 1.3 Core journey

Register or log in (local, Google or Microsoft) -> browse and search events -> pick a show -> view seat map -> select up to 6 seats -> booking created as PENDING with a 10-minute hold -> pay (mock gateway) -> booking CONFIRMED -> email and ticket. Failure paths that must all work: payment fails, hold expires, user cancels, duplicate click or retry, two users want the same seat, payment succeeds after the hold expired.

### 1.4 Non-goals

Real payments, refunds beyond the mock, seat-map editor, multi-currency conversion, mobile apps, recommendation engine, cloud deployment.

### 1.5 Non-functional targets (measured locally; always record the hardware)

| Target | Value |
| --- | --- |
| Double bookings under contention | 0 (5,000 concurrent attempts on 200 seats) |
| Seat-map read p95, cached | under 150 ms |
| Booking create p95 at 200 rps | under 300 ms |
| Hold expiry delay | under 30 s after TTL |
| Redis or Kafka restart | no data loss, automatic recovery |
| Idempotent retries | same key always yields the same outcome |
| Graceful shutdown | zero failed requests during a rolling restart under load |

## 2. Architecture

### 2.1 Shape by phase

| Phases | Deployables |
| --- | --- |
| 1-3 | One Spring Boot app `ticketing-app`, modular monolith with modules: `identity`, `catalog`, `booking` (includes seat inventory), `payment`, `notification`, `shared` |
| 4-5 | `gateway`, `catalog-service` (identity + catalog), `booking-service` (bookings + seat inventory), `payment-service` (mock), `notification-service` |

Seat inventory lives with booking, not catalog, because seat locking and booking rows must commit in one database transaction. Catalog tells booking about new shows through events (see Phase 4).

### 2.2 Repository layout

```
ticketing/
  pom.xml                      (parent, dependencyManagement, plugins)
  libs/shared/                 (error model, Money, ids, web utils, test fixtures)
  apps/ticketing-app/          (phases 1-3)
  apps/gateway/  apps/catalog-service/  apps/booking-service/
  apps/payment-service/  apps/notification-service/   (phase 4)
  frontend/                    (React + Vite)
  infra/compose/               (docker-compose.yml, prometheus, grafana, otel)
  infra/k6/                    (load scripts)
  docs/                        (adr/, playbook/, runbooks/, architecture.md,
                                failure-scenarios.md, progress.md, review-queue.md)
  .github/workflows/ci.yml
  .env.example  README.md
```

### 2.3 Key design decisions (write each as an ADR when first reached)

1. PostgreSQL is the source of truth for seat state. Redis is only an optimization (cache and a fast-reject lock). Correctness never depends on Redis.
2. The last line of defense against double booking is a database constraint (partial unique index), not application code.
3. Events are published with the transactional outbox, never by dual write.
4. The booking saga is orchestrated by booking-service (ADR compares choreography).
5. Money is stored as integer minor units plus currency code, never floating point.
6. Times are stored as UTC `timestamptz`; shows carry the venue time zone for display.
7. Access tokens are short-lived JWTs (RS256); refresh tokens are opaque, hashed in the database, rotated on every use.
8. Roles are separate apps, not profiles.

## 3. Tech Stack and Version Policy

Pin versions in the parent POM (Spring Boot BOM) at project start and record them in ADR-001. Use the latest stable Java 21-compatible releases and re-check compatibility of Spring Boot, Spring Cloud and Resilience4j before adding each.

| Layer | Choice | Phase |
| --- | --- | --- |
| Language, build | Java 21, Maven wrapper | 0 |
| Web | Spring MVC, Bean Validation, springdoc-openapi, ProblemDetail | 1 |
| Persistence | Spring Data JPA, Hibernate, HikariCP, Flyway, PostgreSQL | 1 |
| Mapping | MapStruct (Lombok only for logging and builders; never on JPA entities for equals/hashCode) | 1 |
| Security | Spring Security, resource server (JWT), OAuth2 client, Nimbus JOSE | 1 |
| Cache, limits, locks | Redis (Lettuce), Spring Cache, Caffeine, Lua | 2 |
| Scheduling | `@Scheduled` plus ShedLock | 1-2 |
| Mail | Spring Mail plus Mailpit | 2 |
| Messaging | Kafka (KRaft) or Redpanda, Spring Kafka | 3 |
| Resilience | Resilience4j | 4 |
| Gateway | Spring Cloud Gateway | 4 |
| Observability | Actuator, Micrometer, Prometheus, Grafana, OpenTelemetry, Jaeger, JSON logs | 1-5 |
| Testing | JUnit 5, Mockito, AssertJ, Awaitility, Testcontainers, WireMock, REST-assured, ArchUnit, JaCoCo, Spring Modulith tests | all |
| Load, profiling | k6, JFR, VisualVM, Eclipse MAT | 5 |
| Packaging, CI | Docker multi-stage, Compose, GitHub Actions | 0 |
| Frontend | React, Vite, TypeScript | 1 |

## 4. Profiles and Configuration

### 4.1 Environment profiles (exactly one active)

| Profile | Purpose | Key differences |
| --- | --- | --- |
| `local` | App in IDE, dependencies in Docker | localhost hosts, SQL logging, Swagger on, CORS for http://localhost:5173, Actuator mostly exposed |
| `test` | Unit and slice tests | No external connections, fixed `Clock` |
| `it` | Integration tests | Testcontainers URLs injected dynamically, real Flyway migrations |
| `docker` | Full stack in Compose | Service-name hosts, JSON logs, env-driven config |
| `k8s` | kind or minikube | ConfigMaps and Secrets, probe groups, graceful shutdown |
| `perf` | Load testing | Quiet logs, tuned pools, sampling reduced, SQL logging off |
| `prod` | Production-like | Swagger off, Actuator on a separate management port behind admin role, strict CORS, secure cookies, fail fast on missing secrets |

### 4.2 Feature profiles (additive via groups)

`mock-oidc` / `real-oidc`; `mock-payment` / `stripe-test` (optional); `chaos` (fault injection in the mock payment service); `inmemory-ratelimit` / `redis-ratelimit`; `mailpit`; `observability`; `virtual-threads`.

```yaml
spring:
  profiles:
    group:
      local: [mock-oidc, mock-payment, mailpit, redis-ratelimit]
      docker: [mock-oidc, mock-payment, mailpit, redis-ratelimit, observability]
      perf: [mock-payment, redis-ratelimit, virtual-threads]
      prod: [real-oidc, redis-ratelimit, observability]
```

### 4.3 Typed configuration tree (all validated at startup)

```yaml
ticketing:
  booking:
    hold-ttl: 10m
    max-seats-per-booking: 6
    expiry-scan-interval: 15s
  security:
    access-token-ttl: 15m
    refresh-token-ttl: 7d
    issuer: http://localhost:8080
    cors-allowed-origins: [http://localhost:5173]
    refresh-cookie: { name: rt, same-site: Strict, secure: false }   # secure=true outside local
  rate-limit:
    booking: { capacity: 5, refill-per-second: 1 }
    login:   { capacity: 10, refill-per-second: 0.2 }
    anonymous-browse: { capacity: 60, refill-per-second: 20 }
  cache:
    seat-map-ttl: 5s
    event-list-ttl: 60s
    ttl-jitter-ratio: 0.2
  idempotency: { ttl: 24h }
  payment: { base-url: http://localhost:8080/mock-gateway, webhook-secret: ${PAYMENT_WEBHOOK_SECRET}, connect-timeout: 1s, read-timeout: 3s }
  outbox: { poll-interval: 500ms, batch-size: 100 }
```

### 4.4 Profile rules

1. Never disable authentication or authorization through a profile. Relax only CORS, token lifetimes, logging and Swagger.
2. Secrets come from environment variables. Commit `.env.example` only.
3. A startup test boots the app with the `prod` profile and dummy secrets and asserts Swagger and sensitive Actuator endpoints are unreachable.
4. A missing required property must fail startup with a clear message.
5. If a profile list becomes hard to explain, simplify it.
6. Break-it drill: start with the wrong profile and observe which bean is missing or which behavior changes; document it.

## 5. Domain Model

### 5.1 Tables

PostgreSQL. All ids are UUID. Every table has `created_at` and `updated_at` (timestamptz). Columns marked (V) carry a `version bigint` for optimistic locking.

**identity**

| Table | Columns and constraints |
| --- | --- |
| `users` | id, email (citext, unique), password\_hash (nullable for social-only users), display\_name, status (ACTIVE, LOCKED, DELETED), version (V) |
| `user_roles` | user\_id, role (USER, ORGANIZER, ADMIN); PK (user\_id, role) |
| `user_identities` | id, user\_id, provider (LOCAL, GOOGLE, MICROSOFT), provider\_subject, email, email\_verified; UNIQUE (provider, provider\_subject) |
| `refresh_tokens` | id, user\_id, family\_id, token\_hash (SHA-256), expires\_at, revoked\_at, replaced\_by, ip, user\_agent; indexes on token\_hash and family\_id |
| `audit_log` | id, actor\_id, action, entity\_type, entity\_id, details (jsonb), at |

**catalog**

| Table | Columns and constraints |
| --- | --- |
| `venues` | id, name, city, address, timezone (IANA name) |
| `venue_sections` | id, venue\_id, name, row\_count, seats\_per\_row, price\_tier (STANDARD, PREMIUM, VIP) |
| `events` | id, organizer\_id, title, description, category, status (DRAFT, PUBLISHED, CANCELLED), search\_vector (tsvector, generated), version (V) |
| `shows` | id, event\_id, venue\_id, starts\_at, ends\_at, sales\_open\_at, status (SCHEDULED, ON\_SALE, CANCELLED, COMPLETED), version (V) |
| `show_pricing` | show\_id, price\_tier, price\_minor, currency; PK (show\_id, price\_tier) |

**booking (includes seat inventory)**

| Table | Columns and constraints |
| --- | --- |
| `show_seats` | id, show\_id, section\_name, row\_label, seat\_number, price\_minor, status (AVAILABLE, HELD, BOOKED), hold\_booking\_id, hold\_expires\_at, version (V); UNIQUE (show\_id, section\_name, row\_label, seat\_number) |
| `bookings` | id, user\_id, show\_id, status (PENDING, CONFIRMED, CANCELLED, EXPIRED, FAILED), total\_minor, currency, expires\_at, confirmed\_at, version (V) |
| `booking_items` | id, booking\_id, show\_seat\_id, price\_minor, active boolean; **partial UNIQUE index on (show\_seat\_id) WHERE active** |
| `idempotency_keys` | user\_id, key, request\_hash, status (IN\_PROGRESS, COMPLETED), response\_status, response\_body (jsonb), expires\_at; PK (user\_id, key) |

**payment**

| Table | Columns and constraints |
| --- | --- |
| `payments` | id, booking\_id, amount\_minor, currency, status (INITIATED, SUCCEEDED, FAILED, REFUNDED), provider\_ref, idempotency\_key (unique), version (V) |
| `webhook_events` | id, provider\_event\_id (unique), payload, received\_at, processed\_at |

**messaging and infra (Phase 2-3 onward)**

| Table | Columns and constraints |
| --- | --- |
| `outbox_events` | id (bigserial, preserves order), event\_id (uuid, unique), aggregate\_type, aggregate\_id, event\_type, payload (jsonb), headers (jsonb), published\_at, attempts |
| `processed_messages` | consumer, message\_id, processed\_at; PK (consumer, message\_id) |
| `shedlock` | name (PK), lock\_until, locked\_at, locked\_by |
| `notifications` | id, user\_id, type, channel, status (PENDING, SENT, FAILED), payload, attempts |

### 5.2 Index plan (each index gets an EXPLAIN before/after in its playbook card)

- `show_seats (show_id, status)` for seat-map and availability counts; covering variant including row\_label, seat\_number, price\_minor, version.
- `bookings (user_id, created_at DESC, id DESC)` for my-bookings cursor pagination.
- Partial `bookings (expires_at) WHERE status = 'PENDING'` for the expiry scan.
- `events` GIN on `search_vector`; `events (status, category)`; `shows (event_id, starts_at)`.
- `refresh_tokens (token_hash)` unique; `outbox_events (id) WHERE published_at IS NULL` partial.
- Explain why each index slows writes and which ones you chose not to add.

### 5.3 State machines (illegal transitions throw a domain exception and are unit-tested)

| Entity | Allowed transitions |
| --- | --- |
| Booking | PENDING -> CONFIRMED, EXPIRED, CANCELLED, FAILED. CONFIRMED -> CANCELLED (before show start). All other states are terminal |
| Seat | AVAILABLE -> HELD -> BOOKED; HELD -> AVAILABLE (expiry, failure, cancel); BOOKED -> AVAILABLE (cancel after confirm) |
| Payment | INITIATED -> SUCCEEDED or FAILED; SUCCEEDED -> REFUNDED |

### 5.4 Invariants (also written as SQL consistency checks used by the reconciliation job in Phase 3)

1. A seat belongs to at most one active booking item (enforced by the database).
2. A BOOKED seat belongs to exactly one CONFIRMED booking.
3. A booking has 1 to 6 seats, all from the same show.
4. Booking total equals the sum of its item prices; all amounts are positive.
5. CONFIRMED requires a SUCCEEDED payment for the exact total.
6. EXPIRED, CANCELLED and FAILED bookings hold no seats.
7. Sales happen only between `sales_open_at` and show start.

## 6. API Catalog

Base path `/api/v1`. JSON. Bearer JWT unless marked public. Every endpoint is documented in OpenAPI and covered by at least one security test.

| Method | Path | Access | Notes |
| --- | --- | --- | --- |
| POST | `/auth/register` | public | Rate limited. Argon2 or bcrypt |
| POST | `/auth/login` | public | Rate limited. Returns access token; sets refresh cookie |
| POST | `/auth/refresh` | refresh cookie + CSRF | Rotates refresh token; reuse of a rotated token revokes the whole family |
| POST | `/auth/logout` | refresh cookie + CSRF | Revokes the family |
| GET | `/oauth2/authorization/{google or microsoft}` | public | Starts social login; success redirects to the frontend callback page, which calls `/auth/refresh` |
| GET | `/.well-known/jwks.json` | public | Public keys for token validation |
| GET, PATCH | `/users/me` | USER | Profile |
| GET | `/events` | public | Filters q, city, category, from, to; cursor, limit (max 50), sort |
| GET | `/events/{id}` | public | ETag |
| POST, PUT | `/events`, `/events/{id}` | ORGANIZER (owner) or ADMIN | Validation, optimistic lock via If-Match |
| POST | `/events/{id}/publish`, `/events/{id}/cancel` | owner or ADMIN | State machine |
| GET, POST | `/events/{id}/shows` | public / owner | Creating a show generates seats |
| GET, POST | `/venues` | public / ADMIN or ORGANIZER | Includes sections |
| GET | `/shows/{id}/seats` | public | Seat map, ETag, cached |
| POST | `/bookings` | USER | Requires `Idempotency-Key`; body {showId, seatIds\[\]}; 201 with PENDING booking and expiresAt |
| GET | `/bookings/{id}` | owner or ADMIN | IDOR protected |
| GET | `/bookings` | USER | My bookings, cursor |
| POST | `/bookings/{id}/payments` | owner | Starts payment; 202 Accepted with payment id |
| POST | `/bookings/{id}/cancel` | owner | PENDING or CONFIRMED rules |
| GET | `/bookings/{id}/events` | owner | SSE stream of status changes (Phase 3) |
| GET | `/bookings/{id}/ticket` | owner | PDF or QR (Could) |
| POST | `/webhooks/payments` | HMAC signature | Replay-protected, idempotent |
| GET | `/admin/reports/revenue` | ADMIN | Window functions and CTE report |
| GET, POST | `/admin/dlq`, `/admin/dlq/{id}/replay` | ADMIN | Phase 3 |
| POST | `/admin/reconciliation/run` | ADMIN | Phase 3 |
| (internal) | `/mock-gateway/charges` | local and test profiles only | Mock payment provider |

## 7. Cross-Cutting Standards

### 7.1 Errors

Always RFC 7807 `ProblemDetail` plus extension fields `code`, `traceId`, `errors[]` (field, message). Never leak stack traces or SQL. Codes: `VALIDATION_FAILED`, `UNAUTHENTICATED`, `FORBIDDEN`, `NOT_FOUND`, `SEAT_UNAVAILABLE`, `HOLD_EXPIRED`, `BOOKING_STATE_INVALID`, `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `RATE_LIMITED`, `CONFLICT_VERSION`, `PAYMENT_FAILED`, `DEPENDENCY_UNAVAILABLE`. Map exceptions in one `@RestControllerAdvice`. Tests assert status and code for every failure path.

### 7.2 Pagination

Cursor (keyset) pagination only for lists that can grow: opaque base64 cursor containing the sort key and id. Response: `{items, nextCursor}`. Default limit 20, max 50. Benchmark offset vs keyset on a million rows once (Phase 5) and record the result.

### 7.3 Idempotency (POST /bookings and payments)

1. Header `Idempotency-Key` required (UUID). Missing means 400 `IDEMPOTENCY_KEY_REQUIRED`.
2. Compute `request_hash` = SHA-256 of method, path and canonical body.
3. Insert (user\_id, key, IN\_PROGRESS) in the same transaction as the business write.
4. Same key and same hash, completed: replay the stored response with header `Idempotency-Replayed: true`.
5. Same key, different hash: 422 `IDEMPOTENCY_KEY_REUSED`. Same key still in progress: 409 `IDEMPOTENCY_IN_PROGRESS`.
6. TTL 24 hours; a scheduled job deletes expired keys.
7. Break-it drill: 20 parallel identical requests must create exactly one booking.

### 7.4 Security rules

- Access JWT: RS256, 15 minutes, claims `sub`, `roles`, `iss`, `aud`, `exp`, `jti`. Keys from environment or mounted files, never committed. Rotate with `kid`.
- Refresh token: random 256-bit opaque value, only its hash stored, HttpOnly cookie, `SameSite=Strict`, `Secure` outside `local`, path `/api/v1/auth`. Rotated on every use; reuse of an old token revokes the family.
- The access token lives only in frontend memory (not localStorage). Bearer endpoints are stateless and exempt from CSRF. Cookie-authenticated endpoints (`/auth/refresh`, `/auth/logout`) require a CSRF token (double-submit cookie) plus Origin check.
- CORS: explicit origin allow-list from config, never `*` with credentials; explicit methods and headers; cache preflight.
- Social login: authorization code with PKCE and state/nonce validation. Identity key is (provider, subject), never email. Auto-link to an existing account only when the provider reports a verified email. Absent email means a complete-profile step.
- Ownership checks on every resource lookup by id (prevents IDOR). Return 404 rather than 403 for other users' bookings.
- Headers: HSTS (non-local), `X-Content-Type-Options`, `Content-Security-Policy` for the SPA, `Referrer-Policy`, frame protection.
- Passwords: Argon2id or bcrypt, minimum length 12, no composition rules, breached-password check optional. Login errors never reveal whether the email exists.
- Mass assignment: DTOs only; role and status fields never bindable from request bodies.

### 7.5 Logging

JSON logs in `docker`, `k8s`, `prod`. MDC keys: `traceId`, `spanId`, `userId`, `requestId`. Never log tokens, passwords, full emails (mask), card data or request bodies on auth endpoints. Log levels: ERROR actionable, WARN degraded but handled, INFO business events, DEBUG local only.

### 7.6 Metrics (Micrometer; tags must be low cardinality: never userId, bookingId or raw paths)

`ticketing_booking_created_total{result}`, `ticketing_booking_confirmed_total`, `ticketing_seat_hold_expired_total`, `ticketing_cache_requests_total{cache,result}`, `ticketing_ratelimit_rejected_total{scope}`, `ticketing_outbox_pending` (gauge), `ticketing_outbox_publish_latency_seconds`, `ticketing_saga_compensations_total{reason}`, `ticketing_idempotent_replays_total`, plus Hikari, JVM, HTTP server and Kafka client metrics.

### 7.7 Time and money

Inject a `Clock` bean everywhere; never call `Instant.now()` directly in domain code. Store UTC; convert with the venue time zone only at the edge. Money is a `Money` value object (long minor units, ISO currency). `BigDecimal` only for display formatting. Default currency INR.

### 7.8 Transactions and JPA rules

- `spring.jpa.open-in-view=false`. Transactions start in the application layer, are as short as possible, and contain no remote calls, no sleeps and no message publishing (use the outbox).
- Read use cases use `@Transactional(readOnly = true)`. Know and demonstrate rollback rules (checked exceptions do not roll back by default) and the self-invocation trap.
- All associations are LAZY. Lists use DTO projections or fetch joins, never entity graphs returned to controllers. Set `default_batch_fetch_size`. No Lombok `@Data` on entities; equals and hashCode based on id (documented approach).
- Add a query-count assertion helper (datasource-proxy or Hibernate statistics) to integration tests that guard list endpoints.

### 7.9 Testing standards

- Pyramid: many unit tests, a solid layer of slice and integration tests with Testcontainers, a few end-to-end journeys, plus dedicated concurrency, resilience and load tests.
- Use Testcontainers with `@ServiceConnection` and reusable singleton containers; never rely on a developer's local database.
- No `Thread.sleep`; use Awaitility. No test depends on another test's data; use builders and per-test cleanup.
- Concurrency tests use `ExecutorService` with a `CountDownLatch` start gate and assert end state in the database, not return values.
- ArchUnit rules: modules do not access each other's `.internal` packages; controllers do not use repositories; no field injection.
- JaCoCo is reported with a sanity gate (about 70 percent line coverage on domain and application packages). Coverage is a smoke alarm, not a goal; mutation testing (PIT) is a Could.

## 8. Build Plan

Each task lists: Learn first, Build, Accept, Tests, Break it, Cards. Tags: Must, Should, Could. \[LEARNER WRITES\] marks code the learner writes first with the agent as reviewer.

### 8.0 Phase 0: Foundation (about 2 days)

Goal: a green, reproducible skeleton that every later phase builds on.

**P0-T1 Repo and build (Must).** Learn first: Maven multi-module, dependencyManagement, Java toolchains. Build: parent POM, `libs/shared`, `apps/ticketing-app`, Maven wrapper, Spotless, Checkstyle, JaCoCo, ArchUnit baseline test (module boundary rules), gitleaks pre-commit hook. Accept: `./mvnw verify` passes on a clean clone.

**P0-T2 Local infrastructure (Must).** Learn first: Docker Compose, healthchecks, volumes, networks. Build: `infra/compose/docker-compose.yml` with Compose profile `core`: Postgres, Redis, Mailpit, mock-oauth2-server; healthchecks, memory limits, named volumes; `.env.example`. Accept: `docker compose --profile core up -d` becomes healthy; data survives restart.

**P0-T3 Application skeleton (Must).** Learn first: Spring Boot auto-configuration, profiles and groups, `@ConfigurationProperties`, Flyway. Build: profile groups from section 4, typed `ticketing.*` properties, Flyway `V1__baseline.sql`, Actuator health, JSON logging with a `requestId` MDC filter, OpenAPI page, `Clock` bean. Accept: app starts under `local`; a startup test with the `prod` profile asserts Swagger is off and sensitive Actuator endpoints are not reachable; a missing required property fails startup clearly.

**P0-T4 CI (Must).** Build: GitHub Actions workflow running build, tests (Testcontainers works on hosted runners), Spotless and gitleaks. Accept: green on main; failing test turns the build red.

**P0-T5 Docs scaffold (Must).** Build: README skeleton, `docs/playbook/_template.md`, `docs/progress.md`, `docs/review-queue.md`, ADR-001 (version pins), ADR-002 (modular monolith first), ADR-003 (database is source of truth for seats). Cards: spring-profiles-config, flyway-migrations, docker-compose-local.

Break it (Phase 0): run with the wrong profile; break a Flyway checksum by editing an applied migration and read the error; stop Postgres and read the readiness endpoint.

### 8.1 Phase 1: Monolith Core (about 3 weeks)

Goal: a correct booking engine with real authentication, solid persistence and a usable UI. Correctness first; speed comes later.

**P1-T1 Local authentication and tokens (Must)**

- Learn first: password hashing, JWT structure, RS256 vs HS256, refresh rotation, Spring Security filter chain and `SecurityContext`.
- Build: register, login, refresh, logout; RS256 keys from environment; JWKS endpoint; refresh rotation with family revocation on reuse; stateless filter chain; CSRF enabled only for cookie-authenticated endpoints; roles loaded into claims.
- Accept: section 7.4 holds; login never reveals whether an email exists.
- Tests: token expiry, tampered signature, `alg: none` rejected, wrong audience, rotated refresh token replay revokes the family, concurrent refresh of the same token yields one winner.
- Break it: forge tokens in each way listed; replay a stolen refresh token; measure hash time and tune the work factor.
- Cards: authn-jwt, refresh-rotation, password-hashing.

**P1-T2 Google and Microsoft login (Must)**

- Learn first: OAuth2 vs OpenID Connect, authorization code with PKCE, state and nonce, ID token validation, JWKS, why email is not an identity key.
- Build: two client registrations configured from environment variables (secrets never committed); under `mock-oidc` both point at mock-oauth2-server. Success handler: find or create by (provider, subject); link to an existing user only when the provider reports a verified email; otherwise create a separate account or ask to complete the profile; set the refresh cookie and redirect to the frontend callback page, which calls `/auth/refresh`. No tokens in URLs.
- Provider specifics to handle: Google returns `email_verified`; Microsoft may return no email or an unverified one and issues tenant-specific `iss`, so use the multi-tenant configuration deliberately and key on subject (`sub`/`oid`). Register the exact redirect URI per environment.
- Accept: both providers work with real accounts once manually; automated tests cover the matrix below with the mock server.
- Tests: first login creates user and identity; repeat login reuses it; verified-email link; unverified email does not link; tampered `state` rejected; expired authorization code; missing email path; provider unreachable gives a friendly error and local login still works.
- Break it: wrong redirect URI; mismatched `state`; account-takeover attempt using an unverified email.
- Cards: oauth2-oidc-pkce, account-linking.

**P1-T3 Authorization (Must)**

- Learn first: RBAC vs ownership checks, `@PreAuthorize`, IDOR, method security.
- Build: roles USER, ORGANIZER, ADMIN; resource ownership checks in the application layer; 404 for others' resources.
- Tests: a parameterized role-by-endpoint matrix test; IDOR attempts on bookings and events.
- Break it: change an id in a request and prove access is denied; remove a check on purpose and watch the test fail.
- Cards: rbac-and-ownership.

**P1-T4 Catalog write side (Must)**

- Learn first: JPA entity lifecycle, cascade, orphan removal, bidirectional pitfalls, batch inserts, why identity-generated ids defeat batching.
- Build: venues, sections, events, shows, pricing; publishing state machine; creating a show generates all its `show_seats` in one transaction.
- Accept: a 5,000-seat show is created in well under a second.
- Tests: validation, state transitions, ownership, seat count equals sections times rows times seats.
- Break it: insert 10,000 seats with default settings and time it; enable `hibernate.jdbc.batch_size` and `order_inserts` and compare; record both numbers.
- Cards: jpa-entity-lifecycle, batch-inserts.

**P1-T5 Catalog read side and the N+1 drill (Must)**

- Learn first: lazy vs eager, `LazyInitializationException`, open-session-in-view and why it is off, fetch join vs `@EntityGraph` vs projection vs batch fetching, keyset pagination, Postgres full-text search.
- Build: `GET /events` with filters, full-text search, cursor pagination, DTO projections; ETag on details. Seed script creates about 2,000 events and 5,000 shows.
- Accept: list endpoints run a constant, small number of queries regardless of page size (asserted).
- Tests: query-count assertions, pagination stability under inserts, filter combinations.
- Break it: first implement the list with entities and lazy loading to cause N+1 and capture the query count; trigger `LazyInitializationException` deliberately; fix with a projection; compare `EXPLAIN` before and after each index.
- Cards: lazy-vs-eager, n-plus-one, keyset-pagination, indexing-basics.

**P1-T6 Seat map (Must)**

- Build: `GET /shows/{id}/seats` returning seats grouped by section and row with status and price, via a covering-index projection; ETag from a show-level version.
- Accept: a 5,000-seat show returns in one query.
- Tests: grouping, ETag 304 behavior, seat status accuracy after bookings.
- Cards: seat-map-query.

**P1-T7 Booking creation and the concurrency ladder (Must)**

- Learn first: ACID, isolation levels and anomalies (dirty read, non-repeatable read, phantom, write skew), MVCC, row locks, deadlocks, optimistic vs pessimistic locking, partial unique indexes.
- Build in four steps, keeping each step's test:
  1. Naive read-check-write with no locking. Write a 200-thread test on one seat and on 50 seats with 200 competing users. Watch it double book.
  2. Optimistic locking with `@Version` on `show_seats`, bounded retries with jitter. Measure the conflict and retry rate.
  3. &#91;LEARNER WRITES\] Pessimistic: `SELECT ... FOR UPDATE` on the requested seat rows in sorted id order, validate status, mark HELD, create booking and items. First lock in request order to produce a real deadlock (user 1 asks for seats A,B and user 2 for B,A), then fix by sorting.
  4. Single conditional `UPDATE ... WHERE status = 'AVAILABLE'` with a row-count check, as a comparison. Record throughput and p95 of options 2 to 4 in an ADR and choose one (default expectation: option 3). The partial unique index on `booking_items` is added after step 1 as the permanent backstop and its violation is translated to `SEAT_UNAVAILABLE`.
- Rules: at most 6 seats, one show, show on sale, hold expiry = now + `hold-ttl`, total computed on the server. `FOR UPDATE SKIP LOCKED` is not used for bookings (all-or-nothing needs all rows); it belongs to workers such as the expiry job.
- Expiry job (basic): every 15 seconds find PENDING bookings past `expires_at`, process in batches with `FOR UPDATE SKIP LOCKED`, mark EXPIRED, deactivate items, release seats.
- Accept: the 200-thread test ends with every seat in exactly one active booking at most, no deadlock exceptions escape, losers receive `SEAT_UNAVAILABLE`.
- Break it: step 1 failure; unsorted-lock deadlock; kill the app mid-transaction and verify nothing is half-written; run two app instances and observe the expiry job running twice (fixed in Phase 2).
- Cards: pessimistic-vs-optimistic, deadlocks, isolation-levels, seat-hold-expiry.

**P1-T8 Payment stub, confirmation and cancellation (Must)**

- Build: `PaymentGateway` interface with a synchronous `FakeGateway` under `mock-payment`; paying a PENDING booking confirms it and marks seats BOOKED; paying after expiry returns 409 `HOLD_EXPIRED`; cancel rules from the state machine.
- Tests: state machine unit tests; pay and cancel racing (exactly one wins via `@Version` on booking); double pay; pay after expiry.
- Break it: run pay and cancel concurrently 100 times and assert the invariant queries from section 5.4 return zero violations.
- Cards: state-machines, transactions-propagation-rollback (include the self-invocation trap and checked-exception rollback demo).

**P1-T9 Idempotency (Must)**

- Learn first: idempotent vs safe methods, retry semantics, request hashing.
- Build: section 7.3 exactly. The key row and business write commit in the same transaction, so a crash leaves nothing behind.
- Tests: replay returns the stored response; different body gives 422; 20 parallel identical requests create one booking.
- Cards: idempotency-keys.

**P1-T10 API quality (Must)**

- Build: global `@RestControllerAdvice` for every code in section 7.1; Bean Validation with custom validators (max seats, future show); MapStruct mappers; OpenAPI snapshot committed and diffed in CI; `If-Match` on event updates; API versioning rule documented.
- Tests: one test per error code; OpenAPI snapshot test.
- Cards: rest-design, problem-details.

**P1-T11 Thin React frontend (Should)**

- Build: login with local form plus Google and Microsoft buttons, events list, seat map with selection, booking with a hold countdown, my bookings. Access token held in memory; silent refresh on load.
- CORS and CSRF drills: call the API from a disallowed origin and read the browser error; observe the preflight in devtools; configure credentials with a wildcard origin and see it rejected; test cookie behavior from `localhost` vs `127.0.0.1` (different sites) to see `SameSite=Strict` in action; forge a cross-origin POST to `/auth/refresh` without the CSRF token and confirm it fails.
- Cards: cors, csrf-and-samesite, token-storage-in-browsers.

**P1-T12 Foundations for operations (Must)**

- Build: explicit HikariCP settings (pool size, timeouts, `leak-detection-threshold`), Actuator `health`, `info`, `metrics`, `prometheus` on a locked-down exposure, `requestId` and `userId` in MDC, seed script producing about 1 million `show_seats`, README run instructions.
- Break it: set pool size to 2 and fire 50 parallel requests to read the timeout error; hold a connection open deliberately and see the leak warning.
- Cards: hikari-connection-pool, actuator-basics.

Phase 1 gate: section 12.

### 8.2 Phase 2: Hardening (about 2-3 weeks)

Goal: make the monolith fast, abuse-proof and observable, and learn how each protection fails.

**P2-T1 Redis cache-aside (Must)**

- Learn first: cache strategies (cache-aside, read-through, write-through, write-behind), TTL and eviction, serialization, Lettuce, key design, what must never be cached.
- Build: Spring Cache on Redis for event list and detail (TTL 60 s, evicted on update) and the seat map (TTL 5 s). Keys follow `tk:v1:<type>:<id>`. JSON serialization only (no Java serialization). Command timeout 200 ms. Redis errors degrade to a cache miss; the request still succeeds.
- Accept: cached seat-map p95 under 150 ms; API stays correct with Redis stopped.
- Tests: hit and miss metrics, invalidation on update, Redis container stopped mid-test.
- Break it: stop Redis during load; observe stale data after an update; change a DTO class and see deserialization failures (versioned keys fix it).
- Cards: caching-strategies, redis-basics, cache-keys-and-serialization.

**P2-T2 Cache failure drills (Must)**

- Reproduce each failure with a script, capture database QPS, then fix:
  - Stampede: expire a hot key under 500 concurrent readers. Fix with per-key single-flight (Caffeine loader or Redis lock), jittered TTL and early refresh.
  - Penetration: repeated requests for non-existent ids. Fix with input validation, short-TTL null caching, optional Bloom filter.
  - Avalanche: many keys expiring together. Fix with TTL jitter.
  - Hot key and stale read after write. Fix with evict-after-commit ordering and short TTLs.
- Accept: during the stampede test the database receives at most 1-2 queries per key.
- Cards: cache-stampede, cache-penetration, cache-avalanche, cache-consistency.

**P2-T3 Rate limiting (Must)**

- Learn first: token bucket, leaky bucket, fixed window (boundary burst), sliding window log and counter, Lua atomicity in Redis, trusted proxy headers.
- Build in two steps: (1) \[LEARNER WRITES\] an in-memory token bucket with a fake `Clock` and unit tests (`inmemory-ratelimit`); (2) the Redis version as a Lua script using Redis `TIME`, returning allowed, remaining and retry-after (`redis-ratelimit`). Policies per section 4.3: login by IP plus email hash, booking by user, anonymous browse by IP. Responses: 429 with `Retry-After` and `RateLimit-*` headers, problem code `RATE_LIMITED`. Use `X-Forwarded-For` only from a configured trusted proxy.
- Failure policy: if Redis is unavailable, fall back to a per-instance local limiter, increment a metric, never block all traffic. Write this as an ADR.
- Tests: burst of capacity plus one yields exactly one 429; refill over time; 100 parallel requests admit exactly capacity; Redis down falls back; limits are per key, not global.
- Break it: implement GET-then-SET non-atomically and watch it over-admit under concurrency; shared NAT address penalizes many users; Redis restart resets buckets.
- Cards: rate-limiting-algorithms, redis-lua-atomicity.

**P2-T4 Redis fast-reject lock and ShedLock (Must)**

- Build: before the database transaction, try `SET hold:<show>:<seat> <bookingId> NX PX <ttl>`; if it exists, reject quickly with `SEAT_UNAVAILABLE`. This only reduces load: the database still decides. Release on failure, expiry and cancel. Add ShedLock (JDBC provider) to the expiry job and the idempotency cleanup job with sensible `lockAtMostFor` and `lockAtLeastFor`.
- Accept: flushing Redis in the middle of the 200-thread test still produces zero invariant violations; two app instances never run the expiry job at the same time.
- Break it: kill the instance holding a ShedLock; set `lockAtMostFor` shorter than the job runtime and see double execution; discuss why a Redis lock alone cannot guarantee mutual exclusion (pauses, expiry, fencing tokens, the Redlock debate).
- Cards: redis-seat-lock, distributed-lock-limits, shedlock.

**P2-T5 Security hardening (Must)**

- Build: login throttling by IP plus account (avoid hard account lockouts that let attackers lock out victims), security headers and a strict CSP for the SPA, CORS audit, `audit_log` entries for logins, failures, role changes and cancellations, OWASP Dependency-Check or Trivy and gitleaks in CI, a one-page STRIDE threat model in `docs/`.
- Tests: header assertions; throttling; audit entries written; dependency scan fails the build on high severity.
- Break it: run a credential-stuffing script (k6) and watch throttling; try SQL injection payloads against search; store an XSS payload in an event description and show it rendered inert; review each OWASP Top 10 item against the app and record the result.
- Cards: owasp-top10-checklist, security-headers-csp, threat-model.

**P2-T6 Actuator hardening and metrics (Must)**

- Build: management on a separate port under `docker` and `prod`; only `health` public; the rest requires ADMIN; liveness group contains only the app itself, readiness contains Postgres and Redis; custom `HealthIndicator`s (expiry job freshness); custom metrics from section 7.6; Compose profile `obs` with Prometheus and Grafana scraping the app and a first dashboard (request rate, errors, p95, Hikari, cache hit ratio, rate-limit rejections).
- Tests: sensitive endpoints return 401 or 403; with Postgres stopped readiness is DOWN while liveness stays UP.
- Break it: expose all endpoints, read `/env` and `/heapdump` as anonymous (then fix); add `userId` as a metric tag and watch the series count explode; make a health indicator slow and see it block.
- Cards: actuator-security, probes-liveness-readiness, micrometer-cardinality.

**P2-T7 In-process events, async work, retry (Should)**

- Build: on BookingConfirmed publish an application event handled with `@TransactionalEventListener(AFTER_COMMIT)`; send the email asynchronously on a bounded `ThreadPoolTaskExecutor` (core 2, max 4, queue 100, rejections counted); Spring Retry with exponential backoff; record in `notifications`; Mailpit shows the mail.
- Break it: call an `@Async` method from the same class (proxy bypass); fill the queue; make email fail and prove the booking is unaffected; crash the app right after commit and observe the lost email, which motivates the outbox in Phase 3.
- Cards: spring-events-and-transactions, async-thread-pools, spring-retry.

**P2-T8 Pool and thread experiments (Should)**

- Build: temporarily add a slow remote call inside a transaction and run a small k6 load; observe Hikari `pending` and timeouts; fix by moving the call outside the transaction; tune Tomcat threads and compare. Record results.
- Cards: pool-exhaustion, tomcat-thread-model.

**P2-T9 CI quality gates (Should)**

- Add: coverage sanity gate, ArchUnit, dependency scan, OpenAPI diff, Testcontainers reuse for speed.

Phase 2 gate: section 12.

### 8.3 Phase 3: Asynchronous Flows (about 2-3 weeks)

Goal: reliable event-driven behavior with no lost or duplicated effects. After this phase the project is resume-ready.

**P3-T1 Kafka foundations (Must)**

- Learn first: topics, partitions, offsets, consumer groups, rebalancing, ordering guarantees, `acks`, idempotent producer, delivery semantics, retention, compaction.
- Build: Compose profile `async` (Kafka in KRaft mode, or Redpanda). Topics `ticketing.booking.v1` and `ticketing.payment.v1` keyed by booking id (ordering per booking matters), `ticketing.notification.v1` keyed by user id, plus `.dlt` topics. Event envelope: `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `aggregateId`, `traceId`, `payload`. Producer `acks=all` with idempotence on; consumers commit offsets only after processing.
- Accept: a Testcontainers round-trip test passes.
- Cards: kafka-basics, partitions-and-ordering, delivery-semantics.

**P3-T2 Transactional outbox (Must)**

- Build: state changes (booking created, confirmed, expired, cancelled; payment requested) write an `outbox_events` row in the same transaction. \[LEARNER WRITES\] the relay: poll unpublished rows ordered by id in batches using `FOR UPDATE SKIP LOCKED`, publish with the aggregate id as key, mark published after the broker acknowledges, cap attempts and park poison rows, delete old rows. Metrics: `ticketing_outbox_pending` and publish latency.
- Accept: with Kafka down, bookings still succeed and the backlog drains after recovery, in order per booking.
- Tests: relay crash after publish but before marking yields a duplicate which consumers tolerate; two relays never double-claim a row; a poison row does not block others.
- Cards: outbox-pattern, dual-write-problem, skip-locked-workers.

**P3-T3 Idempotent consumers, retries, DLQ (Must)**

- Build: the consumer's effect and a `processed_messages` insert in one transaction; error handler with exponential backoff then dead-letter topic; admin endpoints to list and replay dead letters; state guards so an older event never overwrites newer state.
- Tests: the same message twice produces one effect; a crash mid-processing re-delivers safely; a poison message reaches the DLT after N attempts; replay works; out-of-order events are ignored by the guard.
- Break it: shrink `max.poll.interval.ms` to cause a rebalance during processing; send duplicates; send a malformed payload.
- Cards: idempotent-consumer, dlq-and-replay, consumer-rebalancing.

**P3-T4 Async payments, mock provider, signed webhook (Must)**

- Build: paying creates a payment (INITIATED) and a payment-requested event; the payment module calls the mock gateway over HTTP (`RestClient`, connect timeout 1 s, read timeout 3 s); the gateway later calls `/webhooks/payments`. Webhook rules: HMAC-SHA256 over timestamp plus body, headers `X-Signature` and `X-Timestamp`, reject timestamps older than 5 minutes, constant-time compare, dedupe by `provider_event_id`. The result becomes a payment event consumed by booking to confirm or fail. Under the `chaos` profile the mock gateway adds latency, random 500s, duplicate webhooks, out-of-order callbacks and late success. A success arriving after the booking EXPIRED triggers a refund event.
- Tests: valid, invalid, replayed and stale signatures; duplicate webhooks; gateway outage; late success after expiry.
- Cards: webhooks-hmac, payment-flow, late-payment-handling.

**P3-T5 Notifications over messaging (Must)**

- Build: the notification module consumes booking events and sends mail (Mailpit) idempotently; remove the Phase 2 in-process listener. Retries with backoff, then DLT.
- Break it: stop Mailpit; watch retries and the DLT; restart and replay.

**P3-T6 Live status: polling vs SSE (Should)**

- Build: polling with ETag and `Retry-After`; then SSE at `/bookings/{id}/events` with 15 s heartbeats and `Last-Event-ID` resume. Browser `EventSource` cannot send an Authorization header, so use a fetch-based SSE client or a short-lived single-use stream ticket.
- Tests: events delivered; disconnect cleans up the emitter; no emitter leak after 1,000 connects and disconnects.
- Compare the cost of polling vs SSE for 1,000 clients and record it.
- Cards: polling-sse-websocket.

**P3-T7 Graceful shutdown (Should)**

- Build: `server.shutdown=graceful` with a 30 s timeout; consumers stop polling and commit; the relay finishes its batch; SSE streams close cleanly.
- Accept: SIGTERM during a k6 run produces zero failed requests. Then `kill -9` and verify duplicates are absorbed by idempotency.
- Cards: graceful-shutdown.

**P3-T8 Reconciliation (Should)**

- Build: a scheduled and admin-triggerable job that runs the section 5.4 invariant queries and cross-checks bookings and payments (SUCCEEDED payment for a non-CONFIRMED booking triggers refund or flag; CONFIRMED without payment alerts; payments stuck INITIATED for 15 minutes are resolved), writing results to a `reconciliation_runs` table and a metric.
- Tests: seed inconsistent data and assert each defect is detected.
- Cards: reconciliation.

Phase 3 gate: section 12. Resume-ready checkpoint: add the project to the resume with only the Phase 1-3 items that are complete.

### 8.4 Phase 4: Distribution (about 3 weeks)

Goal: split the monolith along the boundaries already proven, and make failures between services safe.

**P4-T1 Prove the boundaries first (Must)**

- Build: Spring Modulith verification test plus ArchUnit rules; replace any cross-module entity or repository access with facades or events; each module's public API documented.
- Break it: add a forbidden dependency on purpose and watch the build fail. Do not start extraction until this test is green.
- Cards: modular-monolith, module-boundaries.

**P4-T2 Extract payment-service (Must)**

- Why first: it is already asynchronous.
- Build: new Spring Boot app with its own database (`payment_db` on the same Postgres container), its own Flyway migrations, Kafka producers and consumers, the webhook endpoint and the mock gateway. Share only the event envelope and `Money` through `libs/shared`. Migrate existing payments by copying the table, then remove the module from the monolith.
- Accept: the full booking flow works end to end; no cross-database access exists.
- Cards: strangler-fig-extraction, database-per-service.

**P4-T3 Extract notification-service (Must)**

- Same approach as P4-T2. Its inbox is `ticketing.notification.v1` plus booking events.

**P4-T4 Split catalog and booking (Must)**

- Build: `catalog-service` owns identity, venues, events, shows. `booking-service` owns show seats, bookings, idempotency keys and the booking outbox. Catalog publishes `ShowCreated` (sections, prices, start and sales-open times) through its own outbox; booking consumes it idempotently (upsert) to generate `show_seats` and keeps a small `show_snapshots` read model updated by `ShowUpdated` and `ShowCancelled`. Services never share tables; remove cross-service foreign keys; booking keeps only `user_id`. Every service validates the JWT itself via JWKS.
- Break it: stop booking-service while catalog creates shows, then restart and confirm the backlog is processed; deliver `ShowUpdated` before `ShowCreated` and confirm the guard handles it; detect shows without seats via reconciliation and replay.
- Cards: data-ownership, event-carried-state-transfer, eventual-consistency.

**P4-T5 API gateway (Must)**

- Learn first: reactive basics (Mono and Flux), non-blocking rule (never block inside filters), reverse proxy, edge vs internal concerns.
- Build: Spring Cloud Gateway routing `/auth`, `/oauth2`, `/events`, `/venues`, `/users` to catalog; `/bookings` and `/shows/*/seats` to booking; `/webhooks/payments` to payment. Global filters: correlation id (`X-Request-Id`), JWT validation via JWKS, strip any inbound `X-User-*` headers, request size limit, access log. Centralized CORS at the gateway only. Coarse per-IP rate limiting at the gateway (Redis); fine per-user limits stay in the services. Per-route timeouts and circuit breaker with fallback.
- Break it: spoof `X-User-Id` from a client and confirm it is ignored; stop a downstream service and check the fallback; run two gateway instances to show the single point of failure and how to remove it.
- Cards: api-gateway, gateway-vs-service-mesh, cors-at-the-edge.

**P4-T6 Booking saga (Must)**

- Learn first: saga vs two-phase commit, orchestration vs choreography, compensating actions, semantic locks, timeouts.
- Build: booking-service orchestrates, with saga state persisted and queryable (`GET /admin/sagas/{bookingId}`):
  1. Create booking PENDING, hold seats, write outbox `PaymentRequested`.
  2. payment-service charges and emits `PaymentSucceeded` or `PaymentFailed`.
  3. Succeeded: confirm booking, seats BOOKED, emit `BookingConfirmed`. Failed: mark FAILED, release seats.
  4. Hold timeout: EXPIRED, release seats, emit `BookingExpired`; payment-service voids the payment or refunds if success arrives late. Every step is idempotent and keyed by booking id. Compensation failures are retried and eventually alert.
- Tests (fault injection at every boundary): crash after step 1 before publish; payment succeeds while booking consumer is down; duplicate `PaymentSucceeded`; `PaymentSucceeded` after expiry; `PaymentFailed` after expiry; refund failure retried.
- Accept: after every fault scenario the invariant queries and the reconciliation job report zero violations.
- Cards: saga-pattern, compensating-transactions, orchestration-vs-choreography, two-phase-commit.

**P4-T7 Resilience4j (Must)**

- Build on payment-service to provider calls: timeout 3 s; retry up to 3 times with exponential backoff and jitter, only for timeouts and 5xx and only because requests carry an idempotency key; circuit breaker (sliding window 20 calls, 50 percent failure threshold, 30 s open, 5 half-open probes); bulkhead of 10 concurrent calls; fallback moves the payment to a retry state instead of failing the booking. Document a timeout budget: gateway 10 s, service 5 s, provider call 3 s, so inner timeouts are always shorter than outer ones. Retry at one layer only (ADR).
- Tests (WireMock): fixed delay, 500 faults, connection reset, slow response body; breaker opens, half-opens and closes; retry storm demonstration with retries at two layers, then the fix.
- Cards: timeouts-retries-backoff, circuit-breaker, bulkhead, retry-storms.

**P4-T8 Contract tests (Should)**

- Build: Pact or Spring Cloud Contract for HTTP APIs and for event schemas. Rule: only add optional fields; breaking changes bump `schemaVersion` and run both versions during migration.
- Break it: remove a field in the producer and see the contract test fail in CI.

**P4-T9 Distributed tracing (Should)**

- Build: OpenTelemetry through the Micrometer tracing bridge, OTLP to Jaeger; context propagated through HTTP and Kafka headers; `traceId` in every log line.
- Accept: one booking appears as a single trace across gateway, booking, payment and notification.
- Break it: lose context at an `@Async` executor and at a Kafka consumer, then fix with context propagation.
- Cards: distributed-tracing, context-propagation.

**P4-T10 Probes and optional Kubernetes (Should/Could)**

- Build: liveness and readiness per service; Compose `depends_on` with health conditions. Optional: kind or minikube manifests with Deployments, Services, ConfigMaps, Secrets, resource requests and limits, probes and an HPA; do a rolling update under k6 load.
- Break it: set a tiny memory limit and watch OOMKilled; fail readiness and see the pod leave the Service; misconfigure liveness into a restart loop.
- Cards: kubernetes-basics, rolling-updates.

**P4-T11 Cross-service data practices (Must, short)**

- Build: one expand-and-contract schema change executed across two deployments without downtime (for example rename a column); per-service Flyway; `pg_dump` backup and a real restore into a fresh database.
- Cards: zero-downtime-migrations, backup-restore.

Phase 4 gate: section 12.

### 8.5 Phase 5: Proof and Polish (about 2 weeks)

Goal: turn a working system into evidence an interviewer can trust.

**P5-T1 Complete observability (Must)**

- Build: Grafana dashboards stored as JSON in the repo: RED per service, saga and outbox backlog, Kafka consumer lag, Hikari, JVM (heap, GC), cache hit ratio, rate-limit rejections. Alert rules: error rate above 2 percent for 5 minutes, p95 above 500 ms, outbox pending above 1,000 for 5 minutes, growing consumer lag, readiness failures, non-empty DLQ, open circuit breaker. Every alert links to a runbook in `docs/runbooks/`.
- Cards: red-and-use-methods, slo-and-alerting.

**P5-T2 Data scale (Must)**

- Build: seed 1 million or more bookings; benchmark offset vs keyset pagination; `EXPLAIN (ANALYZE, BUFFERS)` for the five hottest queries with before and after numbers; enable `pg_stat_statements` and review top queries. Partitioning bookings by month is a Could.
- Cards: query-tuning, pg-stat-statements.

**P5-T3 Flash-sale load test (Must)**

- Build: k6 scenario: one show with 200 seats; ramp to 5,000 virtual users over 30 seconds using pre-issued tokens; each user tries 1 to 4 random seats and some retry with the same idempotency key. After the run, assert with SQL: seats sold equals bookings confirmed, zero invariant violations. Report success count, errors by code, p50, p95, p99, throughput, and Hikari and Kafka behavior. Run variants (with and without cache and rate limiting), a 30-minute soak test for leaks, and a stress ramp to find the breaking point.
- Output: `docs/perf/flash-sale-report.md` with hardware description and graphs. Only claim numbers you actually measured.
- Cards: load-testing, little-law-and-capacity.

**P5-T4 JVM and database analysis (Must)**

- Build: capture a JFR recording, thread dump and heap dump under load; analyze with VisualVM or Eclipse MAT; enable GC logging and compare G1 settings and heap sizes; find one real hotspot and optimize it with before and after numbers.
- Break it: introduce a memory leak (static map or `ThreadLocal`) and find it in the heap dump; introduce a deadlock and find it with a thread dump.
- Cards: jvm-memory-and-gc, heap-and-thread-dumps, jfr-profiling.

**P5-T5 Virtual threads comparison (Should)**

- Build: enable the `virtual-threads` profile and compare throughput and latency on I/O-heavy endpoints; observe that the Hikari pool becomes the limit; discuss pinning with `synchronized` and blocking I/O, and `ThreadLocal` use. Record the results honestly even if the gain is small.
- Cards: virtual-threads.

**P5-T6 Failure scenarios (Must)**

- Build: `docs/failure-scenarios.md`, each scenario actually executed with expected behavior, observed behavior, the metric or alert that fired, and recovery steps: Redis down; Kafka down; Postgres down and slow; payment provider slow or down; duplicate requests; crash mid-saga; consumer rebalance; clock skew between instances; pool exhaustion; stale cache.

**P5-T7 Documentation and resume (Must)**

- Build: README with architecture diagram, three-command quick start, feature table, benchmark results, ADR index and a 3-minute demo script; an interview story bank with eight stories drawn from the project (concurrency bug, N+1 fix, cache stampede, saga compensation, outbox, rate limiter, social-login security decision, load-test finding); resume bullets in the form action, technique, measured result, only for completed work.

**P5-T8 Optional extras (Could)** Read replica and replica-lag demo, PgBouncer, partitioned bookings, PIT mutation testing, JMH microbenchmark, MinIO plus ticket PDF with QR code, Elasticsearch search, feature flags, Spring Batch settlement report, Toxiproxy network faults. Do these only after every Must is done.

## 9. Local Infrastructure

Everything runs in Docker Compose on a laptop. Memory figures are starting points; tune after measuring.

| Service | Port | Memory limit | Compose profile |
| --- | --- | --- | --- |
| PostgreSQL | 5432 | 512 MB | `core` |
| Redis | 6379 | 128 MB | `core` |
| Mailpit (SMTP 1025, UI 8025) | 8025 | 64 MB | `core` |
| mock-oauth2-server | 8082 | 256 MB | `core` |
| Kafka (KRaft) or Redpanda | 9092 | 768 MB | `async` |
| Prometheus | 9090 | 256 MB | `obs` |
| Grafana | 3000 | 256 MB | `obs` |
| Jaeger (and OTLP collector if needed) | 16686 | 256 MB | `obs` |
| App containers (gateway and 4 services) | 8080 and up | `-Xmx256m` to `-Xmx384m` each | `services` |

Rough budget: `core` about 1 GB; plus `async` about 1.8 GB; plus `obs` about 2.6 GB; the full microservice stack about 5 GB. Phases 1-3 should run comfortably on 8 GB; Phases 4-5 prefer 16 GB. If memory is tight: use Redpanda, run `obs` only when needed, run one app instance except in the multi-instance drills, and stop the stack during k6 runs you do not need to observe.

Rules: every container has a healthcheck and a memory limit; data lives in named volumes; credentials come from `.env`; `docker compose --profile core up -d` is the only command needed for Phase 1.

## 10. CI and Quality Pipeline

| Stage | Contents | Runs |
| --- | --- | --- |
| Validate | Spotless, Checkstyle, gitleaks | every push |
| Test | Unit and slice tests | every push |
| Integration | Testcontainers tests (Postgres, Redis, Kafka) | every push |
| Architecture | ArchUnit and Spring Modulith verification | every push |
| Security | OWASP Dependency-Check or Trivy (dependencies and images) | every push, fails on high severity |
| API | OpenAPI snapshot diff | every push |
| Build | Docker images (multi-stage, layered jars) | main |
| Contracts | Pact or Spring Cloud Contract (Phase 4) | every push |
| Nightly | Concurrency stress (many iterations), k6 smoke, optional PIT mutation testing | scheduled |

Keep the push pipeline under about 10 minutes (reuse containers, split slow tests into the nightly job). A red main is fixed before anything else.

## 11. Documentation Deliverables

- `docs/playbook/`: one card per topic, using exactly the card names listed in each task; `docs/playbook/README.md` is the index.
- `docs/adr/`: one ADR per decision, short (context, options, decision, consequences). Planned list: 001 version pins; 002 modular monolith first; 003 database is the source of truth for seats; 004 UUIDs and money in minor units; 005 RS256 JWT with rotating refresh tokens; 006 social-login identity key and linking rule; 007 locking strategy (results of the concurrency ladder); 008 cache strategy and invalidation; 009 rate-limit algorithm and failure policy; 010 Redis lock as optimization only; 011 outbox instead of dual write; 012 Kafka topics and keys; 013 orchestrated saga; 014 retries at one layer; 015 gateway responsibilities; 016 database per service; 017 virtual-thread outcome.
- `docs/runbooks/`: one page per alert (symptom, likely causes, checks, fix, escalation).
- `docs/failure-scenarios.md`, `docs/perf/flash-sale-report.md`, `docs/architecture.md` (diagrams), `docs/threat-model.md`, `docs/progress.md`, `docs/review-queue.md`.
- README: what it is, architecture diagram, quick start, feature table, measured results, link to ADRs, what you would do next.

## 12. Phase Gate Checklists

A phase is complete only when every line is true.

**Phase 0**

- Clean clone builds with `./mvnw verify`; Compose `core` healthy; CI green.
- `prod`-profile startup test passes; ADR-001 to 003 written.

**Phase 1**

- All Must tasks done; the 200-thread booking test passes on every run; invariant queries return zero rows.
- Query-count assertions guard every list endpoint; every error code has a test.
- Local and social login tests pass (and one manual real login per provider); role and IDOR matrix passes.
- Idempotency tests pass; OpenAPI snapshot committed; all Phase 1 cards complete.
- The learner can explain at a whiteboard, without notes: the booking flow, the lock ladder and why ordering prevents deadlock, refresh-token rotation, how the N+1 was found and fixed.

**Phase 2**

- Stampede, penetration and avalanche drills reproduced and fixed with evidence.
- Rate limiter tests pass (atomicity, fallback); flushing Redis mid-test leaves invariants intact; two instances never double-run jobs.
- Actuator locked down; readiness and liveness behave correctly with dependencies stopped; metrics visible in Grafana.
- Dependency scan and gitleaks clean in CI; threat model written.

**Phase 3**

- Outbox, duplicate delivery, poison message and replay tests pass; webhook signature tests pass.
- Graceful shutdown test shows zero failed requests; reconciliation detects every seeded defect.
- README and a first load-test number exist. Resume-ready checkpoint reached.

**Phase 4**

- Modulith and ArchUnit verification green before and after extraction; the full stack runs from Compose.
- Saga fault matrix passes with zero invariant violations; gateway ignores spoofed identity headers.
- Resilience tests show the breaker opening and closing; one booking is visible as a single trace.

**Phase 5**

- Flash-sale report with hardware description and zero double bookings; soak test shows no leak.
- Dashboards and alerts exist with runbooks; every failure scenario executed and documented.
- README, demo script, interview story bank and resume bullets complete.

## 13. Risks, Cut List, Timeline, Starter Prompts

### 13.1 Risks

- Scope creep: only the Must items gate a phase. Coulds are for after Phase 5.
- Version incompatibility between Spring Boot, Spring Cloud, Resilience4j and Testcontainers: check compatibility tables before adding each dependency and record in ADR-001.
- Laptop memory: follow the Compose profile strategy in section 9.
- Provider friction: Microsoft app registration may push toward an Azure account that asks for a card. Never enter a card. Fall back to testing the Microsoft flow against the mock OIDC server and state this in the README.
- Time: if behind, cut in the order below.

### 13.2 Cut order (never cut tests, the concurrency ladder, idempotency, the outbox or the saga)

1. All Could items. 2. Kubernetes (P4-T10). 3. Contract tests (P4-T8). 4. Virtual-thread comparison (P5-T5). 5. SSE (P3-T6, keep polling). 6. Distributed tracing (P4-T9). Phase 4 as a whole can shrink to payment-service plus gateway plus saga if time runs out; list on the resume only what is finished.

### 13.3 Suggested calendar (assumes about 3-4 focused hours a day alongside daily DSA practice; slip dates, never skip order)

| Dates | Target |
| --- | --- |
| Dec 1-3 | Phase 0 |
| Dec 4-24 | Phase 1 |
| Dec 25 - Jan 14 | Phase 2 |
| Jan 15 - Jan 31 | Phase 3, then add the project to the resume and start applying |
| Feb 1-21 | Phase 4 |
| Feb 22 - Mar 7 | Phase 5 |
| March | Polish, mock interviews, applications |

### 13.4 Learner prerequisites (before Phase 0)

Install Java 21, Docker, Git, Node.js and an IDE. Create a GitHub repository. Create a Google Cloud OAuth client (keep the consent screen in testing mode and add your own accounts as test users) and, when you reach P1-T2, a Microsoft Entra app registration. Tell the agent your operating system and RAM so it can tune the Compose limits.

### 13.5 Questions the agent must ask before starting

1. Operating system and RAM? 2. Kafka or Redpanda? 3. Mock OIDC server only, or Keycloak as well? 4. Which IDE and Git host? 5. How many hours per week are realistically available?

### 13.6 Starter prompts

- Start: Read SPEC.md completely. Confirm you understand the operating rules in section 0, ask the questions in section 13.5, then begin P0-T1 using the Feature Loop. Do not move to another task until I say so.
- Resume a session: Read docs/progress.md and the current phase in section 8 of SPEC.md. Summarize where we are and propose the next task.
- Review: Review the last task against its Accept criteria and the Definition of Done. List every gap before suggesting new work.
- Quiz: Quiz me on the cards from the current phase, grade me honestly, and update docs/review-queue.md.
- Break it: Run the Break-it drill for the current task, show the failure, explain the cause, then fix it.

## 14. Phase 6 (Optional): Android App with Push Notifications

Start after Phase 3 at the earliest, preferably after Phase 5. Android only: no Apple developer account and no store publishing. Everything is free: React Native with Expo, Android Studio emulator, and the Firebase Spark plan (Firebase Cloud Messaging is free and needs no card).

### 14.1 Decisions

- React Native with TypeScript and Expo using a development build, not Expo Go (remote push on Android is not supported in Expo Go in recent SDKs; verify against current Expo docs before starting).
- The backend sends pushes straight to Firebase Cloud Messaging (FCM) with the Firebase Admin SDK for Java, not through Expo's push service. This keeps the design portable and explainable in interviews. The app obtains the native FCM registration token through the expo-notifications device push token API.
- The emulator must use a Google Play system image, otherwise FCM does not work.
- Push is best effort and never the source of truth. The app always refetches booking state on open and on notification tap.

### 14.2 Backend changes (make them earlier if convenient)

1. `/auth/refresh` and `/auth/logout` accept the refresh token in the request body when the header `X-Client-Type: mobile` is present; mobile login responses return the refresh token in the body. The cookie plus CSRF path for web is unchanged. Test both paths.
2. New `POST /auth/social/{provider}/token` accepts a native ID token and validates signature (provider JWKS), `iss`, `aud` (configured client ids), `exp`, `nonce` when used, and `email_verified`. Same rules as web: identity key is (provider, subject), link only on verified email, then issue your own tokens.
3. Optional: `X-App-Version` header and a minimum-supported-version check at the gateway, since mobile users cannot be forced to update instantly.
4. Mobile login uses the same rate limits as web.

### 14.3 Device data and API

`device_tokens`: id, user\_id, fcm\_token (unique), platform (ANDROID), app\_version, device\_label, last\_seen\_at, created\_at.

- `PUT /devices` registers or refreshes a token: upsert by token; if the token was registered to another user, reassign it to the current user; idempotent.
- `DELETE /devices/{id}` is called on logout.
- Rules: at most 5 devices per user (evict the oldest); update `last_seen_at` on app start; purge tokens unused for 60 days.

### 14.4 Tasks

**P6-T1 Mobile auth contract (Must)**

- Build: item 1 and the device endpoints from section 14.3.
- Tests: body-token refresh works for mobile; rotation and reuse detection still apply; the cookie path still requires CSRF; a mobile header cannot bypass web protections.
- Cards: mobile-auth-flows, token-storage-on-mobile.

**P6-T2 Native Google and Microsoft login (Must)**

- Google: Google Sign-In for Android with an Android OAuth client (package name plus SHA-1 of the debug keystore) and a Web client id configured as the audience of ID tokens.
- Microsoft: MSAL or an authorization-code-with-PKCE flow in the system browser; register the Android platform in Entra with the package name and signature hash. If the registration pushes you toward a card, use the mock OIDC server and document it.
- Rules: system browser or native account picker only, never an embedded webview. Refresh token in Android Keystore-backed secure storage; access token in memory only.
- Backend tests: wrong audience, wrong issuer, expired, tampered, unverified email, replayed nonce are all rejected.
- Break it: send an ID token minted for a different client id and confirm rejection.
- Cards: native-oauth-pkce, id-token-validation.

**P6-T3 Push infrastructure (Must)**

- Learn first: FCM architecture, registration tokens, notification vs data messages, priority, TTL, collapse keys, why tokens change.
- Build: Firebase project on the Spark plan; the service account JSON key comes from an environment variable or mounted file and is never committed (gitleaks guards this and the key is never in the app bundle). A `PushSender` interface with `FcmPushSender` under profile `fcm-push` and a logging fake under `mock-push` for tests and local runs.
- Cards: fcm-architecture, notification-vs-data-messages.

**P6-T4 Push delivery from notification-service (Must)**

- Events that trigger a push: BookingConfirmed, PaymentFailed, BookingExpired, ShowCancelled, plus a hold-expiring-soon reminder 2 minutes before expiry (emitted by a scheduled job in booking-service through the outbox).
- Build: one notification record per (event, user) for idempotency; fan out to all of the user's devices; on `UNREGISTERED` or invalid-token errors delete the token; on transient errors (`UNAVAILABLE`, `INTERNAL`, quota) retry with exponential backoff, then dead-letter; never retry invalid-argument errors. Payloads carry ids and short generic text only: no PII, no tokens. TTL for the expiry reminder equals the time remaining on the hold so stale reminders are never delivered. Collapse key is the booking id so newer updates replace older notifications.
- Metrics: `ticketing_push_sent_total{result}`, `ticketing_push_token_removed_total`.
- Tests: duplicate event produces one push; invalid token is removed; transient failure is retried; multi-device fan-out; user with no devices; reminder suppressed if the booking is already confirmed.
- Break it: duplicate delivery; revoke a token; inject sender failures; deliver a push after the booking expired and confirm the app refetches state instead of trusting the payload.
- Cards: push-delivery-semantics, token-hygiene, notification-idempotency.

**P6-T5 App screens (Must)**

- Build: login (local, Google, Microsoft); events list with cursor-based infinite scroll; seat map; booking with a countdown computed from the server's `expiresAt` and a server-time offset (never trust the phone clock); payment; my bookings; status by polling plus refetch on push.
- Rules: generate one idempotency key per user action and reuse it on retry; map problem codes to friendly messages; flaky networks show a retry option and never create duplicate bookings; single in-flight token refresh shared by all requests.
- Cards: mobile-retries-and-idempotency, clock-skew-and-countdowns.

**P6-T6 Push UX on Android (Must)**

- Build: notification channel creation (Android 8 and above); runtime `POST_NOTIFICATIONS` permission (Android 13 and above) with a graceful denied path; handling for foreground, background and killed states; tap opens the booking screen through a deep link such as `ticketing://bookings/{id}`; token-refresh listener re-registers the token; logout deletes the device registration.
- Break it: deny the permission; kill the app and tap a notification; rotate the token; log out and confirm no further pushes arrive.
- Cards: android-notification-channels, deep-linking.

**P6-T7 Mobile hardening (Should)**

- Build: per-variant API base URL through environment config; cleartext HTTP allowed only in the debug network security config; release build with R8 enabled; minimum-version gate; no secrets in the bundle (client ids are public, the Firebase service account key is not); debug-only network logging.
- Cards: mobile-security-basics.

### 14.5 Local setup notes

The emulator reaches the host at `10.0.2.2`; a physical phone uses the LAN IP or `adb reverse`. Compose services stay unchanged. Use an AVD with Google Play services for push.

### 14.6 Phase 6 gate

- Native Google and Microsoft login work on the emulator (Microsoft may use the mock fallback, documented).
- A confirmed booking produces exactly one push per registered device; duplicate events produce none.
- Invalid tokens are removed automatically; logout stops pushes; the hold countdown stays correct with a skewed phone clock.
- A local APK and a short screen recording demo exist; README has an Android section.

Cost: free. Skip Play Store publishing; share a locally built APK for demos.
