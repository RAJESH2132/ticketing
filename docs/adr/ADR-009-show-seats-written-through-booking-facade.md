# ADR-009: Show seats are written by the booking module, called through a facade in one transaction

- **Status:** Accepted
- **Date:** 2026-12-14
- **Task:** P1-T4 (Catalog write side)

## Context

SPEC 5.1 places `show_seats` in the **booking** module (seat inventory belongs to the module that
holds and books seats). SPEC P1-T4 says "creating a show generates all its `show_seats` in one
transaction", and the show is created by the **catalog** module. SPEC 0.6 forbids a module from
touching another module's repositories or entities; cross-module calls go through a facade
interface or a domain event.

The show row and its seat rows must succeed or fail together: a show with half its seats (or with
none) can be sold wrongly or not at all.

## Decision

Option A. The booking module exposes a public interface in its top-level package:

```java
package com.ticketing.booking;

public interface SeatInventory {
  /** Creates every seat of a show. Must run inside the caller's transaction. */
  int generateSeats(UUID showId, List<SeatBlock> blocks);
}
```

`SeatBlock` is a plain record in `com.ticketing.booking` (section name, row count, seats per row,
price in minor units). Its implementation, entity and repository live in `booking.internal`.
The catalog's `CreateShowService` is `@Transactional` and calls `SeatInventory` inside that
transaction; the implementation uses `Propagation.MANDATORY`, so calling it without a transaction
fails fast instead of silently committing seats on their own.

Learner's choice (2026-12-14): "go as per industry standards". In a modular monolith the usual
practice is a synchronous facade call when two writes need **strong consistency** (all or
nothing), and domain events when the other module may be **eventually consistent**.

## Alternatives considered

| Option | Why not |
| --- | --- |
| B: catalog publishes `ShowCreated`; booking listens and writes seats | Listener in the same transaction (`@EventListener` or `BEFORE_COMMIT`) is the same coupling as A, only hidden. `AFTER_COMMIT` breaks "one transaction": the show can commit while seat generation fails. Events are taught properly with the outbox in Phase 3. |
| C: move `show_seats` into catalog | Contradicts SPEC 5.1; the booking module (P1-T7) locks and updates these rows constantly and must own them. |

## Consequences

- Dependency direction: `catalog -> booking` (catalog uses `SeatInventory`). The booking module
  must not import catalog types, or `modulesAreFreeOfCycles` fails. `SeatBlock` is therefore
  defined in booking, not catalog.
- **Open for P1-T7:** booking will need show facts (on sale? starts at?). A direct
  `booking -> catalog` call would create a cycle. To be decided then; likely options: copy the
  needed facts onto `show_seats`/a booking-owned table at generation time, or dependency inversion
  (an interface owned by booking, implemented in catalog).
- Seat generation runs inside the catalog's transaction, so its batch-insert settings (P1-T4 4d)
  apply to the whole show creation.
