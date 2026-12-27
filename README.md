# Ticketing: an event ticket booking backend

[![CI](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml/badge.svg)](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml)

A production-style ticket booking backend in Java 21 and Spring Boot 4, built step by step as a
learning project. Its hard problems (many users fighting for the same seat, flash-sale traffic,
payment failures) are the reason for every technique in it: transactions and locking, caching,
rate limiting, messaging, sagas, resilience, observability and testing.

**Status:** Phase 0 (foundation) complete. Phase 1 (the booking core) in progress: identity
(P1-T1 to P1-T3) and the catalog write side (P1-T4) are done. See
[`docs/progress.md`](docs/progress.md).

## Architecture

Phases 1-3 are one Spring Boot application, split into enforced modules (a modular monolith,
[ADR-002](docs/adr/ADR-002-modular-monolith-first.md)). Phase 4 splits it into services.

```
                    ┌─────────────────────── ticketing-app ───────────────────────┐
 HTTP ──► filters ──►  identity │ catalog │ booking (+ seats) │ payment │ notification │
 (request ID)       └──────────────────────────────┬──────────────────────────────┘
                                                   │  module rules checked by ArchUnit
                          PostgreSQL (source of truth, Flyway) · Redis (cache only)
```

- PostgreSQL decides who owns a seat; a unique constraint is the last line of defence against
  double booking ([ADR-003](docs/adr/ADR-003-database-is-source-of-truth-for-seats.md)).
- The same jar runs everywhere; behaviour changes only through Spring profiles and environment
  variables.

## Quick start

Requirements: JDK 21, Docker, Git Bash or a Unix shell.

```bash
cp .env.example .env                       # then set your own password in .env
docker compose --profile core up -d        # Postgres, Redis, Mailpit, mock OAuth2 server
./mvnw -q package -DskipTests && java -jar apps/ticketing-app/target/ticketing-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

Then open http://localhost:8080/actuator/health and http://localhost:8080/swagger-ui.html
(Swagger UI is available only in the `local` profile).

Run every check the CI runs: `./mvnw verify` (needs Docker for the Testcontainers tests).

## Features

| Area | Status |
| --- | --- |
| Maven multi-module build, pinned versions, Maven wrapper with checksum | Done (Phase 0) |
| Quality gates: Spotless, Checkstyle, enforcer, ArchUnit module rules, JaCoCo, gitleaks | Done (Phase 0) |
| Local stack in Docker Compose with health checks, memory limits and a smoke test | Done (Phase 0) |
| Profiles (`local`, `test`, `it`, `prod`) and typed, validated configuration | Done (Phase 0) |
| Flyway migrations, tested against real PostgreSQL 18 (Testcontainers) | Done (Phase 0) |
| Actuator health with a locked-down `prod` profile and fail-fast secrets | Done (Phase 0) |
| Request ID on every log line; JSON logs in production | Done (Phase 0) |
| CI on GitHub Actions; `main` protected by a required green build | Done (Phase 0) |
| Authentication: email + password (bcrypt), RS256 access tokens, rotating refresh tokens with reuse detection, CSRF + Origin checks | Done (Phase 1, P1-T1) |
| Google and Microsoft login (OIDC + PKCE), account linking only on a verified email | Done (Phase 1, P1-T2) |
| Authorization: roles in the token, method security, ownership checks (404, IDOR-tested), "my sessions" | Done (Phase 1, P1-T3) |
| Catalog write side: venues with sections; events with a DRAFT → PUBLISHED → CANCELLED state machine and optimistic locking (ETag / If-Match: 412, 428); shows that create every seat in one transaction across modules, with JDBC batch inserts | Done (Phase 1, P1-T4) |
| Event search and listing, seat maps; booking with concurrency control | Planned (Phase 1) |
| Caching, rate limiting, observability | Planned (Phase 2) |
| Kafka, outbox, payment saga | Planned (Phase 3) |
| Microservices split, gateway, resilience | Planned (Phase 4) |

## Catalog API (so far)

| Method and path | Who | Notes |
| --- | --- | --- |
| `GET /api/v1/venues` | anyone | venues with their sections |
| `POST /api/v1/venues` | ORGANIZER, ADMIN | venue + sections in one request |
| `POST /api/v1/events` | ORGANIZER, ADMIN | 201, `ETag: "0"`, starts as DRAFT |
| `PUT /api/v1/events/{id}` | owner, ADMIN | needs `If-Match`; stale → 412, missing → 428 ([ADR-011](docs/adr/ADR-011-event-updates-use-http-preconditions.md)) |
| `POST /api/v1/events/{id}/publish`, `/cancel` | owner, ADMIN | illegal move → 409 |
| `POST /api/v1/events/{id}/shows` | owner, ADMIN | show + prices + every seat in one transaction ([ADR-009](docs/adr/ADR-009-show-seats-written-through-booking-facade.md), [ADR-012](docs/adr/ADR-012-show-creation-rules-and-list-deferred.md)) |

Someone else's event answers 404, exactly like a missing one, so ids cannot be probed
([ADR-008](docs/adr/ADR-008-idor-proven-on-sessions-first.md)).

## Measured results

Measured on a laptop (Ryzen 7 5825U, 16 GB RAM, Windows 11, Docker Desktop, PostgreSQL 18 in
Testcontainers). Single runs, so treat them as rough.

| What | Result |
| --- | --- |
| Create 10,000 seats in one transaction, one INSERT per row (Hibernate defaults) | 10,763 ms, 10,000 statements |
| Same with JDBC batching (`batch_size` 50, `order_inserts`, `reWriteBatchedInserts`) | 1,537 ms, 1 prepared statement (~200 round trips) |
| Create a 5,000-seat show over HTTP | about 1 second on a busy laptop; every build asserts the cause instead (under 50 JDBC statements prepared, [ADR-014](docs/adr/ADR-014-assert-batching-not-wall-clock-time.md)) |

Why 7x and not 50x: batching removes network round trips, not the per-row work in Hibernate and
PostgreSQL. Details and the drill command: [batch-inserts card](docs/playbook/batch-inserts.md).

## Documentation

- Decisions: [`docs/adr/`](docs/adr/) (version pins, modular monolith first, database as the
  source of truth for seats, token and login design, ownership as 404, HTTP preconditions,
  seats written through the booking module)
- Data model: [`docs/diagrams/data-model.html`](docs/diagrams/data-model.html) (tables,
  entities and module layers as Mermaid diagrams; open the file in a browser)
- Playbook, one card per topic: [`docs/playbook/`](docs/playbook/README.md)
- Progress: [`docs/progress.md`](docs/progress.md)

## What's next

Rest of Phase 1: event listing and full-text search with cursor pagination (P1-T5), seat maps
(P1-T6), and booking creation with a 200-thread concurrency test that must never double-book a
seat (P1-T7).
