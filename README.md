# Ticketing: an event ticket booking backend

[![CI](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml/badge.svg)](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml)

A production-style ticket booking backend in Java 21 and Spring Boot 4, built step by step as a
learning project. Its hard problems (many users fighting for the same seat, flash-sale traffic,
payment failures) are the reason for every technique in it: transactions and locking, caching,
rate limiting, messaging, sagas, resilience, observability and testing.

**Status:** Phase 0 (foundation) complete. Phase 1 (the booking core) in progress: identity
(P1-T1 to P1-T3), the catalog (P1-T4 write side, P1-T5 read side) and seat maps (P1-T6) are done. See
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
| Catalog read side: public event list with full-text search (generated `tsvector`, GIN), filters and keyset cursor pagination; event detail with ETag / 304; shows of an event. Every list is a DTO projection with a constant, test-asserted number of SQL statements; indexes chosen with EXPLAIN evidence | Done (Phase 1, P1-T5) |
| Seat map: every seat of a show grouped by section and row, in one SQL query served by a covering index (Index Only Scan); ETag from a per-show version bumped with every seat change, so an unchanged map is a 304 that never runs the seat query | Done (Phase 1, P1-T6) |
| Booking with concurrency control, payment stub, idempotency | Planned (Phase 1) |
| Caching, rate limiting, observability | Planned (Phase 2) |
| Kafka, outbox, payment saga | Planned (Phase 3) |
| Microservices split, gateway, resilience | Planned (Phase 4) |

## Catalog API

| Method and path | Who | Notes |
| --- | --- | --- |
| `GET /api/v1/venues` | anyone | venues with their sections |
| `POST /api/v1/venues` | ORGANIZER, ADMIN | venue + sections in one request |
| `POST /api/v1/events` | ORGANIZER, ADMIN | 201, `ETag: "0"`, starts as DRAFT |
| `PUT /api/v1/events/{id}` | owner, ADMIN | needs `If-Match`; stale → 412, missing → 428 ([ADR-011](docs/adr/ADR-011-event-updates-use-http-preconditions.md)) |
| `POST /api/v1/events/{id}/publish`, `/cancel` | owner, ADMIN | illegal move → 409 |
| `POST /api/v1/events/{id}/shows` | owner, ADMIN | show + prices + every seat in one transaction ([ADR-009](docs/adr/ADR-009-show-seats-written-through-booking-facade.md), [ADR-012](docs/adr/ADR-012-show-creation-rules-and-list-deferred.md)) |
| `GET /api/v1/events` | anyone | PUBLISHED events with an upcoming show; `q` (full-text), `category`, `city`, `from`, `to`; `sort=date\|relevance`; `cursor`, `limit` 1-50 (default 20); 1 SQL statement per page ([ADR-015](docs/adr/ADR-015-public-event-list-query-and-cursor.md)) |
| `GET /api/v1/events/{id}` | anyone (DRAFT: owner, ADMIN) | `ETag`; `If-None-Match` → 304 ([ADR-013](docs/adr/ADR-013-public-event-detail-visibility-etag-and-search-vector.md)) |
| `GET /api/v1/events/{id}/shows` | anyone (DRAFT: owner, ADMIN) | upcoming shows of every status, venue and prices, keyset cursor; 3 SQL statements per page ([ADR-016](docs/adr/ADR-016-event-shows-list-seed-and-explain.md)) |
| `GET /api/v1/shows/{id}/seats` | anyone (DRAFT event: owner, ADMIN) | seats grouped section → row → seat with status and price; `ETag` from the show's seat-map version, `If-None-Match` → 304; 3 SQL statements (2 for a 304) for 5,000 seats ([ADR-017](docs/adr/ADR-017-seat-map-read-version-and-covering-index.md)) |

Someone else's event, or a DRAFT you may not see, answers 404, exactly like a missing one, so ids cannot be probed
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

Read side (P1-T5), local Docker PostgreSQL 18.7, seeded with `scripts/seed/catalog-seed.sql` (2,000 events, 5,000 shows):

| What | Result |
| --- | --- |
| N+1 drill: 50 venues, lazy sections (Hibernate defaults) | 51 statements; fetch join 1; `default_batch_fetch_size: 50` 2 |
| `GET /events`, page size 5, 20 or 50 | exactly 1 SQL statement (asserted in every build) |
| `GET /events/{id}/shows`, page size 5, 20 or 50 | exactly 3 SQL statements (asserted in every build) |
| Public list query (city filter), without vs with `shows (event_id, starts_at)` | 1,771 ms vs 12.7 ms (145,930 vs 7,216 pages read) |

The EXPLAIN drill, the indexes kept and the one not added: [indexing-basics card](docs/playbook/indexing-basics.md).

Seat map (P1-T6), same database with 40 shows × 5,000 seats (200,000 rows, `scripts/seed/explain-seat-map.sql`):

| What | Result |
| --- | --- |
| `GET /shows/{id}/seats`, 5,000-seat show | 3 SQL statements for a 200, 2 for a 304 (asserted in every build) |
| Seat query without vs with the covering index `ix_show_seats_map` | Bitmap Heap Scan, 2,910 pages, 19.9 ms vs Index Only Scan, 103 pages, 11.4 ms |
| Right after 1,200 seat updates, then after `VACUUM` | 2,400 heap fetches (2,504 pages) vs 0 (104 pages) |

Details and trade-offs: [seat-map-query card](docs/playbook/seat-map-query.md).

## Documentation

- Decisions: [`docs/adr/`](docs/adr/) (version pins, modular monolith first, database as the
  source of truth for seats, token and login design, ownership as 404, HTTP preconditions,
  seats written through the booking module, public reads and visibility, list query and cursor,
  shows list, seed and EXPLAIN, seat-map version and covering index)
- Data model: [`docs/diagrams/data-model.html`](docs/diagrams/data-model.html) (tables,
  entities and module layers as Mermaid diagrams; open the file in a browser)
- Playbook, one card per topic: [`docs/playbook/`](docs/playbook/README.md)
- Progress: [`docs/progress.md`](docs/progress.md)

## What's next

Rest of Phase 1: booking creation with a 200-thread concurrency test that must never double-book a
seat (P1-T7).
