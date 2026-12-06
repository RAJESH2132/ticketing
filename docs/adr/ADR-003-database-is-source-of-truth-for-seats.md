# ADR-003: The database is the source of truth for seat state

- **Status:** Accepted
- **Date:** 2026-12-06
- **Task:** P0-T5 (decision recorded now; implemented in P1-T7 and P2-T4)

## Context

The hardest requirement of the system: when many users try to book the same seat at the same
moment (a flash sale), exactly one may get it, and nobody may end up with a seat they didn't
pay for. Application code that checks "is the seat free?" and then writes has a gap between the
check and the write (a check-then-act race), so two requests can both succeed. We also want
Redis for speed, and need to decide whether Redis may ever decide who owns a seat.

## Decision

- **PostgreSQL is the only source of truth for seat state** (`show_seats.status`:
  AVAILABLE, HELD, BOOKED, and the booking that holds it). A seat changes owner only inside a
  database transaction.
- **The last line of defence is a database constraint, not application code:** a partial
  unique index on `booking_items (show_seat_id) WHERE active`, so the database rejects a second
  active booking item for the same seat even if the code has a bug. Its violation is translated
  to the API error `SEAT_UNAVAILABLE`.
- The primary locking strategy is chosen by measurement in P1-T7 (optimistic `@Version`,
  pessimistic `SELECT ... FOR UPDATE` in sorted order, or a conditional `UPDATE`) and recorded in
  ADR-007; the constraint stays underneath whichever one wins.
- **Redis is only an optimisation** (P2-T4): a cache and a fast-reject lock
  (`SET hold:<show>:<seat> NX PX <ttl>`) that turns obvious losers away before they reach the
  database. Redis may say an early "no"; it never says the final "yes". If Redis is down or
  wrong, bookings stay correct, only slower.
- Seat inventory lives in the `booking` module (ADR-002), so holding seats and creating the
  booking commit in one transaction.

## Alternatives considered

1. **Redis as the lock and source of truth.** Rejected: a Redis lock can expire while a slow
   request still runs, and a restart or failover can lose recent writes, so two users could both
   "hold" a seat. Correctness would depend on timing.
2. **Application-level checks only** (`SELECT` then `INSERT`, or Java `synchronized`). Rejected:
   the check-then-act race double-books under concurrency, and `synchronized` only works inside
   one JVM; it breaks as soon as two app instances run.
3. **Serializable isolation for every booking transaction.** Rejected as the default: correct,
   but conflicts surface as serialization failures that need retries, throughput drops under
   contention, and it's harder to reason about than explicit row locks plus a constraint.

## Consequences

**Good**
- Double booking is impossible by construction, even with a code bug or a Redis failure.
- One clear rule for every later feature: whatever caches or queues we add, the database decides.
- The behaviour is testable: P1-T7's 200-thread test must end with at most one active booking
  per seat.

**Bad**
- Every booking needs a database write and locks, so the database is the bottleneck in a flash
  sale; Redis fast-reject and rate limiting (Phase 2) reduce, but don't remove, that load.
- Two layers (Redis and the database) must agree on releasing holds (expiry, failures,
  cancellation); a stale Redis key can wrongly reject a user until it expires (an availability
  cost, never a correctness one).
- Constraint violations must be translated carefully into `SEAT_UNAVAILABLE`, never leaked as
  raw SQL errors.
