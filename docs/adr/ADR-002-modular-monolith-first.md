# ADR-002: Modular monolith first, microservices later

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** P0-T5

## Context

We're building a ticket booking backend that will later be split into separate services
(Phase 4: gateway, catalog, booking, payment and notification services). At the start we don't
yet know the right boundaries between the parts. If we chose microservices first and drew a
boundary wrong, fixing it would mean changing APIs, two databases and two deployments, instead
of refactoring one codebase with the compiler and tests to help. The development machine also
has only about 4 GB of RAM free, which limits how many services can run at once.

## Decision

- Phases 1-3 build **one** deployable, `ticketing-app`, organised as modules: `identity`,
`catalog`, `booking` (including seat inventory), `payment`, `notification`, plus `shared`.
- Each module's public API is its top-level package; everything else lives in `.internal`.
Modules talk only through a public facade or domain events, never through another module's
`.internal` package, repositories or entities (SPEC 0.6).
- The rules are enforced by `ModuleBoundaryTest` (ArchUnit: no `.internal` access across
modules, no cycles) on every `./mvnw verify` and in CI. Spring Modulith verification is added
in Phase 4.
- Data that must change atomically stays in one module: seat inventory lives in `booking`,
because holding seats and creating the booking must commit in one database transaction.
- In Phase 4 we split along the boundaries that have proven stable, starting with
`payment-service`, and keep the module tests green before and after each extraction.

## Alternatives considered

1. **Microservices from day one.** Rejected: the costs of distribution (network failures,
   retries, timeouts, sagas instead of transactions, tracing across services, many deployments
    and too much RAM for this laptop) would arrive before we know the boundaries. Wrong
    boundaries would give a *distributed monolith*: services that always change together and
    call each other on every request.
2. **A plain monolith with no enforced modules.** Rejected: without enforced boundaries every
   class can call every other class (a "big ball of mud"), and splitting it later becomes a
    rewrite instead of an extraction.

## Consequences

**Good**

- One codebase, one build and one deployment: changes that touch several modules are a single
pull request, checked by the compiler and the test suite.
- Data that must stay consistent (seats and bookings) commits in one local transaction, with
no saga needed in Phases 1-3.
- Boundaries are proven in practice before we pay for distribution, so Phase 4 extracts modules
that are already independent.

**Bad**

- Everything runs in one process: a slow or crashing module affects the whole app, and all
modules scale together.
- ArchUnit only sees code dependencies; modules could still couple through shared database
tables or reflection. Each module must own its tables (checked by review until Phase 4).
- The Phase 4 split still costs real work: a database per service, events instead of method
calls, sagas for cross-service flows, and a gateway.
