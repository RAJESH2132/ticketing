# P0-T5 Docs scaffold: questions and answers

Every question asked during P0-T5, with the answer. Newest at the bottom.

## Q1. Check question: modular monolith vs "big ball of mud"; what enforces it in our code?

**Learner:** a modular monolith has boundaries enforced by ArchUnit, so modules can later be
extracted into microservices; a plain monolith has no internal boundaries, everything calls
everything, and it can't easily be split. "Our code enforces modular." ✔ Correct.
- Precisely, what enforces it: `ModuleBoundaryTest` (P0-T1) runs two rules on every build:
  no module may use another module's `.internal` package, and modules must not form cycles.
  Phase 4 adds Spring Modulith verification.
- Both are one deployable; the difference is *enforced* internal structure, not deployment.

## Q2. Check question: why does seat inventory live in the booking module, not catalog?

**Learner:** "To keep related things in one place so it's easy to split." ◐ Partly. That's the
general principle (high cohesion), but not the specific reason.

**The key reason: one database transaction.** Holding seats and creating the booking row must
**commit together or not at all**. If seats lived in `catalog` and bookings in `booking`, the
"hold seats + create booking" step would cross a module boundary, and after the Phase 4 split it
would cross a **service and database** boundary: no single transaction is possible any more, so
you'd need a saga with compensation, and a crash between the two steps could leave seats held
with no booking (or a booking with no seats).
- With both in `booking`, it's one `@Transactional` method and one database commit, even after
  the split (`booking-service` owns both tables).
- Catalog still owns events, venues and shows; it tells booking about new shows through **events**.
- **Rule:** draw module boundaries so that data that must change **atomically** lives in the
  **same** module. Boundaries follow consistency needs, not just "what the thing is called".

## Q3. Check questions (ADR-003): two requests book the same seat; Redis vs database

1. **Learner:** "Both requests insert: double booking." ✔ The name for it: a **check-then-act
   race condition**. Both `SELECT`s run before either `INSERT`, so both see "free". Each
   request's code is correct on its own; the bug only exists when they interleave. That's why
   tests with one user never find it (Phase 1 runs 200 threads on one seat).
2. **Learner:** "The database wins; Redis is only a cache." ✔ Why it's designed that way: Redis
   can be **stale** (a cached "free" from a moment ago) and a Redis lock can be **lost** (it
   expires while a slow request still runs, or Redis restarts or fails over and drops recent
   writes). A database transaction plus a unique constraint can't silently lose a booking.
   Redis only makes the common case faster (cheap early "no"); it never decides "yes".
