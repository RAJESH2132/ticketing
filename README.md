# Ticketing: an event ticket booking backend

[![CI](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml/badge.svg)](https://github.com/RAJESH2132/ticketing/actions/workflows/ci.yml)

A production-style ticket booking backend in Java 21 and Spring Boot 4, built step by step as a
learning project. Its hard problems (many users fighting for the same seat, flash-sale traffic,
payment failures) are the reason for every technique in it: transactions and locking, caching,
rate limiting, messaging, sagas, resilience, observability and testing.

**Status:** Phase 0 (foundation) complete. Phase 1 (the booking core) is next. See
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
| Events, shows and seat maps; booking with concurrency control | Planned (Phase 1) |
| Caching, rate limiting, observability | Planned (Phase 2) |
| Kafka, outbox, payment saga | Planned (Phase 3) |
| Microservices split, gateway, resilience | Planned (Phase 4) |

## Measured results

None yet. Load-test and concurrency results will be added from Phase 1 onwards, with the
hardware they were measured on.

## Documentation

- Decisions: [`docs/adr/`](docs/adr/) (version pins, modular monolith first, database as the
  source of truth for seats)
- Playbook, one card per topic: [`docs/playbook/`](docs/playbook/README.md)
- Progress: [`docs/progress.md`](docs/progress.md)

## What's next

Phase 1: the catalog (venues, events, shows, seat maps), authentication, and booking creation
with a 200-thread concurrency test that must never double-book a seat.
