# ADR-014: The build asserts batching, not wall-clock time

- **Status:** Accepted
- **Date:** 2026-12-26
- **Task:** P1-T5 (found while verifying part 5a); changes how the P1-T4 acceptance rule is checked

## Context

SPEC P1-T4 accepts "a 5,000-seat show is created in well under a second". `ShowIntegrationTest`
asserted `elapsed < 1,000 ms` on every build. In a full `./mvnw verify` on the learner's laptop
(2026-12-26) it took **1,049 ms** and failed, although nothing in seat creation had changed: the
whole suite, several Spring contexts, Docker and the IDE were competing for the CPU. Wall-clock
assertions depend on machine load, so they flake locally and more on shared CI runners. A flaky
test teaches people to ignore red builds.

Learner's choice (2026-12-26): "go with the recommendation, assert batching not time".

## Decision

1. The normal build asserts the **cause** of the speed: creating the 5,000-seat show over HTTP
   prepares **fewer than 50 JDBC statements** (Hibernate `Statistics.getPrepareStatementCount()`),
   plus the exact seat counts per section. With batching the seat INSERT is prepared once and
   reused for every batch; without it there are more than 5,000.
2. The **time** is measured on demand by `SeatBatchingDrillTest` (`-Ddrill=true`) and recorded,
   with the hardware, in the batch-inserts card and the README.
3. Verified both ways on 2026-12-26: with `-Dspring.jpa.properties.hibernate.jdbc.batch_size=0`
   the test fails on the statement count; with the normal settings `ShowIntegrationTest` is 24/24.

## Alternatives considered

| Option | Why not |
| --- | --- |
| Raise the limit (e.g. 2 s) | stops checking "well under a second" and can still flake on a slow runner |
| Best of 3 runs | slower and still machine-dependent; hides the flakiness instead of removing it |
| Keep the 1 s assertion | red builds caused by load, not by code |

## Consequences

- A regression that turns batching off (settings removed, `save()` instead of `persist()`, IDENTITY
  ids) still turns the build red, deterministically.
- `reWriteBatchedInserts` is not covered by the count (it changes what the driver sends, not what
  Hibernate prepares); the drill's timing shows its effect.
- Same principle for the P1-T5 list endpoints: assert query counts, not milliseconds.
