# Batch Inserts

## 1. What and Why

- **What:** sending many INSERTs to the database in one JDBC round trip instead of one trip per
  row. In Hibernate: `hibernate.jdbc.batch_size` (how many statements per batch) and
  `hibernate.order_inserts` (group the same table's inserts together so batches are not broken up).
- **Why it exists here:** creating a show generates every seat (SPEC P1-T4). A 5,000-seat hall =
  5,000 INSERTs. At ~1 ms per round trip that is ~5 s one by one, versus ~100 batches of 50.
  Accept criterion: a 5,000-seat show is created in **well under a second**.
- **The id rule:** batching only works when Hibernate knows each row's id **before** the INSERT.
  - `GenerationType.IDENTITY`: the database makes the id, so `persist()` must run the INSERT
    immediately to learn it → no batching.
  - Our ids: UUIDs set in Java (`Entity.create(...)`) → known up front → batching works.
  - `SEQUENCE` with a pooled allocation also batches (reserves e.g. 50 ids per call).
- **Production failure it prevents:** "create show" on a stadium takes tens of seconds, hits the
  request timeout, and the organizer retries, doubling the load.

## 2. Minimal How

Three things together (part 4c):

1. **Ids known before the INSERT:** `ShowSeat.available(...)` sets `id = UUID.randomUUID()`.
2. **Settings** (`application.yml`):

   ```yaml
   spring:
     jpa:
       properties:
         hibernate:
           jdbc:
             batch_size: 50     # 50 INSERTs per JDBC executeBatch()
           order_inserts: true  # group INSERTs by table so batches stay full
     datasource:
       hikari:
         data-source-properties:
           reWriteBatchedInserts: true  # Postgres driver: one multi-row INSERT per batch
   ```

3. **`persist()`, not `save()`**, inside one transaction (`JpaSeatInventory`):

   ```java
   @Transactional(propagation = Propagation.MANDATORY)
   public int generateSeats(UUID showId, List<SeatBlock> blocks) {
     for (SeatBlock block : blocks)
       for (int row = 0; row < block.rowCount(); row++)
         for (int seat = 1; seat <= block.seatsPerRow(); seat++)
           entityManager.persist(ShowSeat.available(showId, block.sectionName(),
               RowLabels.of(row), seat, block.priceMinor()));   // queued, no SQL yet
     entityManager.flush();                                      // batched INSERTs go out here
     ...
   }
   ```

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| No `batch_size` (the default) | one round trip per row: 10,000 seats ≈ 10.8 s (drill, run A) |
| `GenerationType.IDENTITY` ids | batching silently off: Hibernate must INSERT at `persist()` to learn each id |
| `repository.save()` with an id set in Java and a primitive `@Version` | Spring Data assumes "existing" → `merge()` → a SELECT before every INSERT |
| Inserts to several tables interleaved, no `order_inserts` | batches cut into tiny pieces (show, price, seat, show, …) |
| Driver without `reWriteBatchedInserts` | still one statement per row on the server: fewer round trips, same parse/plan work |
| Huge batch in one persistence context (millions of rows) | memory grows with every managed entity; flush dirty-checks all of them; GC pauses |
| One bad row (duplicate seat) | the whole batch and the whole transaction fail; the error points at the batch, not always the row |
| Batch work split over several transactions | half-written data on failure (a show with part of its seats) |

## 4. How To Handle

| Failure | Guard | Proved by |
| --- | --- | --- |
| No batching | the three settings in section 2 | `SeatBatchingDrillTest` (10,763 → 1,537 ms); `ShowIntegrationTest`: 5,000-seat show prepares < 50 statements (fails with batching off; ADR-014: assert batching, not time) |
| IDENTITY ids | UUIDs made in Java (or `SEQUENCE` with a pooled allocation) | same drill: 1 prepared statement |
| `save()` → merge | `entityManager.persist()` for bulk inserts | same drill |
| Interleaved tables | `order_inserts: true` | settings in run B |
| Millions of rows | not needed yet; at that size use `StatelessSession`, `JdbcTemplate.batchUpdate` or Postgres `COPY`, or flush + clear every N rows when nothing else shares the persistence context | P1-T12 seed (about 1 million `show_seats`) |
| Bad row | database constraints (UNIQUE, CHECK) + `flush()` inside the facade so the error surfaces there | `SeatInventoryIntegrationTest` constraint tests |
| Split transaction | one transaction; facade is `MANDATORY` | `SeatInventoryIntegrationTest`, `ShowCreationRollbackIntegrationTest` |

## 5. How To Check

- Run the drill (Docker on), batching off then on:

  ```powershell
  ./mvnw -pl apps/ticketing-app -am test "-Dtest=SeatBatchingDrillTest" "-Ddrill=true" "-Dspring.jpa.properties.hibernate.jdbc.batch_size=0" "-Dspring.jpa.properties.hibernate.order_inserts=false" "-Dspring.datasource.hikari.data-source-properties.reWriteBatchedInserts=false" "-Dsurefire.failIfNoSpecifiedTests=false"
  ./mvnw -pl apps/ticketing-app -am test "-Dtest=SeatBatchingDrillTest" "-Ddrill=true" "-Dsurefire.failIfNoSpecifiedTests=false"
  ```

- Look for the `DRILL …` line: time and `statementsPrepared` (Hibernate `Statistics`).
- To see batching in logs locally: `logging.level.org.hibernate.orm.jdbc.batch=TRACE`.

### 5a. Evidence

Drill `SeatBatchingDrillTest`, 10,000 seats in one transaction, 2026-12-26 (Docker Desktop on
Windows, Testcontainers Postgres 18):

| Settings | Time | Statements prepared | Round trips |
| --- | --- | --- | --- |
| Default: `batch_size` 0, `order_inserts` false, `reWriteBatchedInserts` false | 10,763 ms | 10,000 | 10,000 |
| `batch_size` 50, `order_inserts` true, `reWriteBatchedInserts` true | 1,537 ms | 1 | ~200 |

7x faster. Not 50x: batching removes round trips, not per-row work (object creation, dirty checking
at flush, two index updates and WAL per row).

### 5b. Break-it drills

1. **10,000 seats, default settings vs batching** (2026-12-26, part 4d).
   - Changed: batching switched off from the command line (run A), then the normal
     `application.yml` (run B).
   - Prediction: none written (to do first next time). Mine was "~200 statements prepared" for
     run B: wrong.
   - Actual:

     ```
     DRILL seats=10000 batch_size=0 order_inserts=false reWriteBatchedInserts=false time=10763 ms statementsPrepared=10000
     DRILL seats=10000 batch_size=50 order_inserts=true reWriteBatchedInserts=true time=1537 ms statementsPrepared=1
     ```

   - Cause: run A waits ~1 ms per row for a round trip (Java → Docker Desktop's VM → Postgres).
     Run B prepares the identical INSERT once and reuses it for ~200 batches; each batch is
     rewritten to one multi-row INSERT. 7x, not 50x: per-row work (Java objects, dirty checking at
     flush, PK + UNIQUE index updates, WAL) remains (Amdahl's law).
   - Undone: nothing to undo; the overrides only lived on the command line.

## 6. Trade-offs

| Option | Gain | Cost |
| --- | --- | --- |
| JPA `persist` + Hibernate batching (chosen) | same entities and rules as the rest of the app; one transaction with the show | persistence context overhead per row; fine for thousands |
| `batch_size` bigger (500, 1000) | fewer round trips | bigger memory per batch, longer lock and error scope; gains flatten once round trips are small |
| `JdbcTemplate.batchUpdate` / `StatelessSession` | no persistence context, faster | hand-written SQL; no dirty checking, no cascades |
| Postgres `COPY` | fastest for millions of rows | outside JPA; separate error handling; not for request-time writes |
| `GenerationType.IDENTITY` | simple, database-made ids | no insert batching at all |
| UUIDs made in Java (chosen) | ids known up front; batching; no sequence round trips | 16-byte keys, random index inserts (time-ordered UUIDs reduce that, SPEC 0.6) |

## 7. Interview Line

**30 seconds:** Creating a show writes one row per seat, so a 5,000-seat hall is 5,000 INSERTs.
One at a time that is one network round trip per row. I turned on JDBC batching: Hibernate sends
50 inserts per round trip, orders them by table, and the Postgres driver rewrites each batch into
one multi-row INSERT. In my drill 10,000 seats went from 10.8 seconds to 1.5. It only works
because the ids are UUIDs made in Java; with database identity columns Hibernate cannot batch.

**3 minutes:**

1. **Mechanism:** `batch_size` groups statements into `executeBatch()`, `order_inserts` keeps
   one table's inserts together, `reWriteBatchedInserts` turns a batch into
   `INSERT … VALUES (…),(…)` on the server.
2. **The id rule:** with IDENTITY, `persist()` must run the INSERT immediately to learn the id, so
   there is never a queue to batch. UUIDs (or a pooled SEQUENCE) avoid that.
3. **A trap I hit:** Spring Data `save()` on an entity with its own id falls back to `merge()`,
   a SELECT per row. Bulk code calls `persist()`.
4. **Numbers and why:** 10,763 ms → 1,537 ms for 10,000 seats, 7x not 50x, because batching
   removes waiting, not the per-row work of Hibernate and Postgres (indexes, WAL).
5. **Larger scale:** for the million-row seed I would leave the persistence context out
   (`StatelessSession`, `JdbcTemplate.batchUpdate`) or use `COPY`, and measure again.
