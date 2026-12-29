# P1-T6 Seat map: questions and answers

Every question the learner asks or answers during P1-T6, with the answer. Plan and status: `docs/progress.md`.

## Q1. Step 1 EXPLAIN (2026-12-28)

**What P1-T6 builds:** `GET /api/v1/shows/{id}/seats`, the full seat map of one show, grouped
section → row → seat, each seat with its status (AVAILABLE, HELD, BOOKED) and price.
Accept rule: **a 5,000-seat show returns in one SQL query.**

### 1.1 One query, grouping in Java
SQL returns flat rows: one row per seat, sorted by section, row and seat number.
```
Stalls | A | 1 | AVAILABLE | 50000
Stalls | A | 2 | BOOKED    | 50000
Stalls | B | 1 | AVAILABLE | 50000
```
Java then walks the list once and nests it: a new section starts when `section_name` changes, a new
row when `row_label` changes. One pass, no extra queries.
Wrong ways: one query per section, or per row (N+1 again: a 20-section venue with 30 rows each
would be 600 queries).

### 1.2 Projection, not entities
Loading 5,000 `ShowSeat` entities puts 5,000 objects into the persistence context, each with a
snapshot copy kept for dirty checking. We only read, so we select exactly the 5 columns we need
into a small record (DTO projection), as in P1-T5.

### 1.3 Covering index (index-only scan)
A normal index gives the row addresses; Postgres then visits the table for the other columns.
A covering index also stores those columns:
```sql
CREATE INDEX ... ON show_seats (show_id, section_name, row_label, seat_number)
    INCLUDE (status, price_minor);
```
Now everything the query needs is in the index → **Index Only Scan**, the table is never read.
Analogy: a phone book that already prints the address next to the name, so you never open the
second book. Catch: Postgres must still check row visibility unless the page is marked
"all-visible" by VACUUM (`Heap Fetches:` in EXPLAIN shows how often it still went to the table).

### 1.4 ETag from a show-level version
Seat maps change all the time (every hold, booking, expiry). Hashing 5,000 rows to build the ETag
means running the big query anyway; it only saves bandwidth. Instead keep **one version number per
show** that goes up by 1 in the same transaction as any seat change. The request then:
1. reads that one number (tiny query);
2. if it equals the client's `If-None-Match` → `304`, the big query never runs;
3. otherwise runs the seat query and returns `200` with `ETag: "<version>"`.

### 1.5 Sort order trap
`row_label` is text. Text sorts character by character: `A, AA, AB, B, C`. A venue with more than
26 rows would show row AA between A and B. Fix: sort by label length first, then by label.

### Check questions (learner answers below)
1. Why do we group the seats in Java instead of running one query per section?
2. What would go wrong if we built the ETag by hashing all 5,000 rows, and what does the
   show-level version save us?

## Q2. Answers to the check questions (2026-12-28)

The learner asked for the answers in detail.

### 2.1 Why group in Java instead of one query per section?
| | One query + group in Java | One query per section (or per row) |
|---|---|---|
| Statements for 20 sections × 30 rows | **1** | 1 + 20 (per section) or 1 + 600 (per row) |
| Grows with venue size? | no, always 1 | yes: this is N+1 |
| Network round trips | 1 | one per query; each costs ~0.5-1 ms even when the query is fast |
| Consistent snapshot? | **yes**: one statement sees one moment in time | no: a seat booked between query 3 and query 4 makes sections disagree with each other |
| Cost of grouping | one pass over a sorted list in memory, microseconds for 5,000 rows | none, but the queries cost far more |

Key points:
1. **Round trips dominate.** The database can return 5,000 small rows in a few ms. 600 separate
   queries pay 600 network round trips, 600 parse/plan/execute cycles and 600 pool checkouts.
2. **Grouping needs sorted input.** Because SQL already sorted by section, row, seat, Java only
   watches for "the section changed" / "the row changed". It never searches; one pass, O(n).
3. **Snapshot.** Under READ COMMITTED each statement sees its own snapshot. One statement = one
   consistent picture of the whole map. Many statements = pieces taken at different moments.
4. Analogy: one trip to the warehouse with a list, sorted on the shelf by aisle, versus one trip
   per aisle.

### 2.2 Why not hash all 5,000 rows for the ETag? What does the show version save?
Hash-based ETag (what P1-T5 event detail could do, because one event is one small row):
1. Load all 5,000 seats (the big query).
2. Build the JSON or hash the rows.
3. Compare with `If-None-Match`; if equal send 304.

Problems:
| Problem | Why it hurts |
|---|---|
| **The big query always runs** | 304 only saves bytes on the wire; the database and the app do 100% of the work every time. The expensive part is not avoided. |
| CPU per request | hashing ~5,000 rows (or ~300 KB of JSON) on every poll |
| Seat maps are polled | a buyer's page refreshes the map every few seconds; thousands of buyers on a hot show multiply the waste |
| Fragile | the hash changes if the JSON format, field order or a serializer setting changes, even though the seats did not |

Show-level version:
1. Every change to any seat of the show (hold, book, release, expire) also runs
   `UPDATE ... SET version = version + 1 WHERE show_id = ?` **in the same transaction**.
2. A request first reads that single number: one row, primary-key lookup, well under 1 ms.
3. Equal to `If-None-Match` → **304, the seat query never runs**. Not equal → run the seat query,
   return 200 with `ETag: "<version>"`.

What it saves: the database work, the app memory and CPU, and the bytes, for every unchanged
request. The cost: one extra tiny write per seat-changing transaction (and on a hot show that one
row becomes a point many transactions update; acceptable because they already lock seat rows,
and noted as a trade-off for P1-T7).

Why "same transaction" matters: if the version were bumped in a separate transaction, a crash
between the two would leave seats changed but the version old → clients keep getting 304 for a
stale map. In one transaction both commit or neither does.

Subtle point: there is a tiny race between reading the version and running the seat query (a
booking may commit in between). We return the version read **before** the seat query; worst
case the client gets newer seats with an older ETag and simply refetches next time. Never the
other way round (old seats with a new ETag), which would hide a change.

## Q3. Decisions (2026-12-28), recorded in ADR-017

The learner chose "go with recommendations" for the three open points. One change while writing
the ADR, explained to the learner:

| # | Decision | Why |
|---|---|---|
| 1 | New table `show_seat_maps (show_id, version)` owned by booking; +1 on every seat change, in the same transaction | each module owns its data; the 304 check reads one row |
| 2 | **Changed:** the controller lives in **catalog**, booking exposes a read door `SeatMapReader` | catalog already uses booking (`SeatInventory`). If booking also asked catalog "is this show visible?", the two modules would depend on each other (a cycle). Arrows must go one way: catalog → booking. |
| 3 | Covering index `(show_id, section_name, row_label, seat_number) INCLUDE (id, status, price_minor)`, kept only if EXPLAIN proves an Index Only Scan | evidence, as in P1-T5 |

Other rules in the ADR: hidden show → 404; ETag `"<version>"`; statements: 3 for a 200, 2 for a
304 (the seat query is skipped); row order by `length(row_label), row_label` so AA comes after Z;
a show with no map row (seed data) → empty map, ETag `"0"`.

Analogy for the cycle: two departments that each need the other's sign-off before acting can
deadlock and can never be split into separate services. One-way arrows keep the Phase 4 split
possible.

## Q4. Step 3 TEST FIRST (2026-12-28)

The learner asked Claude to write the tests. Files:
- `catalog/SeatMapIntegrationTest.java` (new, 20 tests);
- `identity/RoleMatrixIntegrationTest.java`: new row `SEAT_MAP` → 404 for all 4 callers (64 rows).

### 4.1 What each group of tests proves
| Group | Tests | Why it matters |
|---|---|---|
| Grouping and order | sections by name, rows by label, seats by number; every seat once with id, status, tier price; **AA after Z** (28-row hall); seat ids = the database ids | the map is the screen a buyer clicks on: wrong order = wrong seat picked |
| Status accuracy | after one seat BOOKED and one HELD: new statuses, 8 still AVAILABLE, new ETag; another show in the same venue does not leak in; a seat-less seed show → empty map, ETag `"0"` | SPEC "seat status accuracy after bookings" |
| ETag / 304 | fresh show → `"0"`; same ETag → 304, empty body, ETag repeated; old ETag → 200 + `"1"`; `If-None-Match: *` → 304 | the version saves the big query |
| Who sees what | draft: anonymous 404, other organizer 404, owner 200, admin 200; cancelled event: anyone; unknown id 404; `not-a-uuid` 400; bad token 401 | same rule as ADR-013 (404 hides that a draft exists) |
| Acceptance | 5,000-seat arena: 200 in **3** statements (General, Gold, Silver; Silver has 40 rows); 304 in **2** (seat query skipped) | SPEC "a 5,000-seat show returns in one query" |

### 4.2 How a seat change is simulated
P1-T7 (booking) is not built yet, so `changeSeat(...)` does with SQL exactly what a booking will
do: `UPDATE show_seats SET status = ?, version = version + 1 ...` and
`UPDATE show_seat_maps SET version = version + 1 ...`. When P1-T7 exists, its own test must prove
the real booking code bumps the version too (ADR-017 consequences).

### 4.3 Red run (Claude ran it)
`SeatMapIntegrationTest`: 20 run, 16 failures, 3 errors, 1 passed. Reasons, all the expected ones:
| Count | Actual | Why |
|---|---|---|
| 16 | 401 | `/api/v1/shows/*/seats` is not public yet in `SecurityConfig` (anonymous → 401) |
| 2 | "json string can not be null or empty" | the 401 has no body to read |
| 1 | `relation "show_seat_maps" does not exist` | migration V11 not written yet |
| 1 passed | bad token → 401 | already true today; stays as a guard |

`RoleMatrixIntegrationTest`: 64 run, 4 failures (the new SEAT_MAP row): anonymous 401 instead of
404, logged-in callers got Spring's "no such URL" 404 without our `code` field.

## Q5. Step 4 BUILD: the full code, explained line by line (2026-12-28)

The learner asked for "full code". Claude wrote it, ran the tests (green), removed it, and gave it
in chat to type. A copy is kept outside the repo in the session scratchpad.
Claude's run: full `./mvnw clean verify` → 407 run, 0 failures, 3 skipped, Spotless clean,
Checkstyle 0, BUILD SUCCESS.

Two test fixes found while building (Claude's own mistakes in step 3):
| Test | Change | Why |
|---|---|---|
| `should_return304_when_ifNoneMatchIsAWildcard` | **removed** | Spring's `checkNotModified` does not treat `If-None-Match: *` as a match on GET; browsers never send `*` on GET (it is for writes: "create only if nothing exists"); the event detail behaves the same. Not in the SPEC, so not worth custom code. 19 tests now. |
| `FlywayMigrationIntegrationTest` | expects `"11"` too | it lists every applied migration; a new migration must be added there |

### The 15 pieces, in the order to type them
| # | File | New/changed | Module |
|---|---|---|---|
| 1 | `db/migration/V11__show_seat_maps.sql` | new | booking (table) |
| 2 | `booking/SeatMap.java` | new, **public API** | booking |
| 3 | `booking/SeatMapReader.java` | new, **public API** | booking |
| 4 | `booking/internal/domain/ShowSeatMap.java` | new entity | booking |
| 5 | `booking/internal/application/SeatMapRow.java` | new record | booking |
| 6 | `booking/internal/application/JpaSeatMapReader.java` | new | booking |
| 7 | `booking/internal/application/JpaSeatInventory.java` | changed: creates the version row | booking |
| 8 | `catalog/internal/application/ShowNotFoundException.java` | new | catalog |
| 9 | `catalog/internal/application/EventVisibility.java` | new: the visibility rule in one place | catalog |
| 10 | `catalog/internal/application/EventQueryService.java` | changed: uses EventVisibility | catalog |
| 11 | `catalog/internal/infra/EventRepository.java` | changed: `findByShowId` | catalog |
| 12 | `catalog/internal/application/SeatMapResult.java` | new record | catalog |
| 13 | `catalog/internal/application/SeatMapQueryService.java` | new | catalog |
| 14 | `catalog/internal/api/SeatMapController.java` | new | catalog |
| 15 | `config/SecurityConfig.java` | changed: URL is public | config |

### 5.1 V11 migration
| Line | Meaning |
|---|---|
| `show_id uuid PRIMARY KEY` | one row per show; the show id IS the key, so lookup by show is a primary-key read |
| no FK to `shows` | `shows` belongs to catalog; modules do not link tables across (SPEC 0.6), same as `show_seats` |
| `version bigint NOT NULL` + `CHECK (version >= 0)` | the change counter; never negative |
| `INSERT ... SELECT DISTINCT show_id, 0 ... FROM show_seats` | **back-fill**: shows created before V11 already have seats but no row; give each one, starting at 0. Without it, old shows would answer ETag "0" forever even after changes |
| `CREATE INDEX ix_show_seats_map ON show_seats (show_id, section_name, row_label, seat_number)` | the key: find the show's seats and keep them sorted |
| `INCLUDE (id, status, price_minor)` | extra columns stored in the index leaves, not used for searching. Together with the key they hold every column the query reads → Index Only Scan |

### 5.2 `SeatMap` (booking public API)
- A `record` = an immutable data holder; Java writes the constructor, getters, equals and toString.
- Nested records `Section(name, rows)`, `Row(label, seats)`, `Seat(seatId, number, status, priceMinor)`
  mirror the JSON exactly: Jackson turns record components into JSON fields by name.
- It sits in `com.ticketing.booking` (not `.internal`): other modules may use it. That is why
  `status` is a `String`: the `SeatStatus` enum is internal to booking and must not leak out.

### 5.3 `SeatMapReader` (booking public API)
An interface = a promise of two methods; catalog depends on this promise, not on the JPA class.
- `currentVersion(showId)`: the cheap call, one number.
- `read(showId)`: the expensive call, the whole map in one query.
Same pattern as `SeatInventory` (ADR-009): the module's "front door".

### 5.4 `ShowSeatMap` (entity)
| Line | Meaning |
|---|---|
| `@Entity @Table(name = "show_seat_maps")` | Hibernate maps this class to the table |
| `@Id private UUID showId` | primary key = the show id |
| `private long version` **without** `@Version` | `@Version` means "optimistic lock: Hibernate bumps it and checks it on update". Here we want a plain counter we bump on purpose (P1-T7), not a lock on this row |
| `protected ShowSeatMap() {}` | Hibernate needs a no-argument constructor to build objects from rows; `protected` stops normal code from using it |
| `static forNewShow(showId, now)` | a named factory: the only way to create one, always version 0 |

### 5.5 `SeatMapRow`
A flat record: one seat as SQL returns it, before grouping. `status` is the internal enum here
(we are inside booking). `public` because Hibernate calls its constructor from the JPQL
`SELECT new ...`.

### 5.6 `JpaSeatMapReader`
| Line | Meaning |
|---|---|
| `@Service class JpaSeatMapReader implements SeatMapReader` | Spring creates one instance and gives it to whoever asks for a `SeatMapReader`. The class is package-private: nobody outside sees it, only the interface |
| `@Transactional(readOnly = true)` | read-only transaction: Hibernate skips dirty checking and flushing; the database may optimise |
| `SELECT m.version FROM ShowSeatMap m WHERE m.showId = :showId` | JPQL: works on the entity name and fields, not table/column names. Returns just the number, no entity |
| `.getResultStream().findFirst().orElse(0L)` | 0 or 1 result; none → 0 (seed show, ADR-017 7). `getSingleResult()` would throw when there is no row |
| `SELECT new ...SeatMapRow(s.id, ...)` | **DTO projection**: Hibernate builds records straight from the rows. No 5,000 entities, no snapshots |
| `ORDER BY s.sectionName, length(s.rowLabel), s.rowLabel, s.seatNumber` | sorted in SQL so grouping is one pass. `length` first fixes "AA after Z" |
| `.setParameter("showId", showId)` | bound parameter: never glue values into SQL (SQL injection) |
| `group(rows)` | the single pass, below |

How `group` works, on rows `Balcony A1, Balcony A2, Stalls A1, Stalls B1`:
| Row read | Section changed? | Row changed? | Action |
|---|---|---|---|
| Balcony A1 | yes (null → Balcony) | yes (null → A) | new section Balcony, new row A, add seat 1 |
| Balcony A2 | no | no | add seat 2 to row A |
| Stalls A1 | yes | yes (reset to null, so A counts as new) | new section Stalls, new row A, add seat 1 |
| Stalls B1 | no | yes | new row B, add seat 1 |

`rowLabel = null` after a new section: without it, Balcony row A followed by Stalls row A would
look like "the same row" and Stalls' seats would go into Balcony's row.
The lists are added to their parent *first* and filled *afterwards*: the parent holds a reference
to the same list, so later `add` calls show up inside it.

### 5.7 `JpaSeatInventory` change
- `Clock clock` injected (the app already has a `Clock` bean; tests can fix the time).
- `entityManager.persist(ShowSeatMap.forNewShow(showId, clock.instant()))` as the first line of
  `generateSeats`: runs inside the show creation transaction (`MANDATORY`), so show, seats and
  version row commit together or not at all.

### 5.8 Catalog side
| File | Key lines |
|---|---|
| `ShowNotFoundException` | extends `ApiException` → the global handler turns it into 404 `{"code":"NOT_FOUND"}`, same shape as other 404s |
| `EventVisibility.canSee(event, caller)` | the ADR-013 rule moved into one method; `EventQueryService.visibleEvent` now calls it too. Reason: the rule is needed in 3 places now; copies drift apart |
| `EventRepository.findByShowId` | `SELECT e FROM Show s JOIN Event e ON e.id = s.eventId WHERE s.id = :showId`: show and event in **one** statement (entity join on ids, as in 5c) |
| `SeatMapResult(version, map)` | map is `null` when the client's copy is current; `notModified()` says so in words |
| `SeatMapQueryService.get(showId, caller, clientHasVersion)` | (1) visible event or 404; (2) version; (3) ask the controller "does the client already have this version?"; yes → stop; no → load seats |
| `LongPredicate clientHasVersion` | a function `long → boolean` passed in by the controller. The service knows nothing about HTTP headers; the controller knows nothing about versions in the database. This keeps the decision **before** the big query |
| `SeatMapController` | `request.checkNotModified(etag)` compares with `If-None-Match`; then 304 with the ETag and no body, or 200 with ETag and the map |
| `SecurityConfig` | `"/api/v1/shows/*/seats"` added to the public GET list. `*` matches exactly one path segment (the id) |

### 5.9 Why the statement count is 3 / 2
1. `findByShowId` (show JOIN event).
2. `SELECT m.version ...`.
3. `SELECT new SeatMapRow(...)`: all 5,000 seats.
A 304 returns after 2. No lazy loading anywhere: every read is an explicit query.

## Q6. "Add the missing files and code" (2026-12-29)

The learner had typed pieces 1, 2, 4, 5, 6 (V11, `SeatMap`, `ShowSeatMap`, `SeatMapRow`,
`JpaSeatMapReader`); Claude compared them with the verified copy: **identical**. Claude added the
other 10 from that copy:
| Added | Kind |
|---|---|
| `booking/SeatMapReader.java` | new (piece 3) |
| `JpaSeatInventory.java` | changed (piece 7: Clock + version row) |
| `ShowNotFoundException`, `EventVisibility`, `SeatMapResult`, `SeatMapQueryService` | new (8, 9, 12, 13) |
| `EventQueryService.java`, `EventRepository.java` | changed (10, 11) |
| `SeatMapController.java` | new (14) |
| `SecurityConfig.java` | changed (15) |

First test run: everything compiled, but every test class failed at start with
`Could not find a valid Docker environment`: Docker Desktop was not running, so Testcontainers
could not start Postgres. Not a code problem. Fix: start Docker Desktop, rerun.

Rerun with Docker up (Claude ran it, 2026-12-29): `./mvnw clean verify` → 407 run, 0 failures,
3 skipped, but **Spotless failed: 4 files needed formatting** (whitespace in the typed files; the
code itself matched). `./mvnw spotless:apply` fixed them. Final `./mvnw clean verify`:
**407 run, 0 failures, 0 errors, 3 skipped; Spotless 182 files clean; Checkstyle 0; BUILD SUCCESS.**
Lesson: run `./mvnw spotless:apply` after typing, before verify.

## Q7. "I could not understand this kind of complicated code" (the seat-map JPQL query) (2026-12-29)

```java
List<SeatMapRow> rows =
    entityManager
        .createQuery(
            """
            SELECT new com.ticketing.booking.internal.application.SeatMapRow(
                s.id, s.sectionName, s.rowLabel, s.seatNumber, s.status, s.priceMinor)
            FROM ShowSeat s
            WHERE s.showId = :showId
            ORDER BY s.sectionName, length(s.rowLabel), s.rowLabel, s.seatNumber
            """,
            SeatMapRow.class)
        .setParameter("showId", showId)
        .getResultList();
```

### 7.1 The same thing in plain SQL
```sql
SELECT id, section_name, row_label, seat_number, status, price_minor
FROM show_seats
WHERE show_id = '42...'
ORDER BY section_name, length(row_label), row_label, seat_number;
```
"All seats of one show, sorted." Nothing more.

### 7.2 The 3 twists
| Twist | Plain SQL | Our code | Why |
|---|---|---|---|
| Class names, not table names (JPQL) | `show_seats`, `show_id` | `ShowSeat s`, `s.showId` | Hibernate translates entity/field names to table/column names. `s` = nickname for "each seat" |
| Placeholder | `'42...'` | `:showId` + `.setParameter("showId", showId)` | value filled in safely; never glue values into SQL (SQL injection) |
| `SELECT new X(...)` | `SELECT id, ...` | `SELECT new ...SeatMapRow(s.id, ...)` | Hibernate calls `new SeatMapRow(...)` per row → a typed list, not `Object[]` arrays (DTO projection) |

The long `com.ticketing...SeatMapRow` is the class's full name: imports do not work inside a
query string. `"""..."""` is a Java text block = a multi-line string.

### 7.3 The chain, as a sentence
"Entity manager, **create** this query returning `SeatMapRow`s, **set** showId, **give me** the list."
| Call | Does |
|---|---|
| `entityManager` | Hibernate's handle to the database |
| `.createQuery(jpql, SeatMapRow.class)` | prepare; results will be `SeatMapRow` |
| `.setParameter("showId", showId)` | fill `:showId` |
| `.getResultList()` | run it → `List<SeatMapRow>` |

### 7.4 What comes back
```
[ SeatMapRow(a1.., "Balcony", "A", 1, AVAILABLE, 300000),
  SeatMapRow(a2.., "Balcony", "A", 2, AVAILABLE, 300000),
  SeatMapRow(b1.., "Stalls",  "A", 1, BOOKED,    150000), ... ]
```
Flat and sorted; `group(rows)` then folds it into sections → rows → seats.

### 7.5 How to read any query like this
1. Hide the `new ...(...)` part; read the rest as SQL.
2. Translate class → table names in your head (`ShowSeat` → `show_seats`, `showId` → `show_id`).
3. What is inside `new X(...)` = the columns; `X` = the box each row becomes.

**Interview line:** "I use a JPQL constructor projection: one query selects only the columns the
screen needs straight into a record, so 5,000 seats never become managed entities."

## Q8. EXPLAIN drill results (learner ran `scripts/seed/explain-seat-map.sql`, 2026-12-29)

Setup first: V11 had not run on the local database (app not started since). The learner started
the jar once: `Successfully applied 1 migration ... now at version v11`, then the app stopped
because the mock OIDC server (port 8082) was not running. Harmless: Flyway runs before that.
(Spring fetches each OIDC provider's `/.well-known/openid-configuration` at startup, so a provider
that is down can stop the app from starting.)

Data: 40 seeded shows × 5,000 seats = **200,000 seats**. Table 2,858 pages; covering index
**4,027 pages**; unique index 2,054 pages. (1 page = 8 KB.)

### 8.1 Results
| Run | Plan | Pages read (buffers) | Time |
|---|---|---|---|
| A. WITH covering index | **Index Only Scan**, Heap Fetches 0, then Incremental Sort | **103** | 11.4 ms |
| B. WITHOUT it | Bitmap Index Scan on the unique index → **Bitmap Heap Scan** (2,857 table pages) → full Sort | **2,910** | 19.9 ms |
| C1. right after changing 1,200 seats | Index Only Scan, **Heap Fetches 2,400** | 2,504 | 16.9 ms |
| C2. after VACUUM | Index Only Scan, Heap Fetches 0 | 104 | 12.1 ms |
| D. version lookup (304 path) | Seq Scan on a 40-row, 1-page table | 1 | 0.03 ms |

### 8.2 What each one means
- **A vs B: 28x fewer pages.** Without the covering index Postgres finds the 5,000 seats in the
  unique index, then must open the table to read `status`, `price_minor` and `id`. This show's
  seats are spread over 2,857 of the 2,858 table pages (inserted interleaved with the other 39
  shows), so it reads almost the whole table. With the covering index everything is in 103 index
  pages, already grouped by show and sorted.
- **Where the time goes:** in A the scan itself takes ~1.5 ms; the other ~9 ms is the sort. The
  index order is (section, row_label, seat); our ORDER BY needs `length(row_label)`, which the
  index does not store, so Postgres re-sorts. **Incremental Sort** is the smart version: the rows
  are already sorted by section ("Presorted Key: section_name"), so it sorts 3 small groups (one
  per section) instead of all 5,000 at once.
- **C1: Heap Fetches 2,400.** Index Only Scan can skip the table only for pages the *visibility
  map* marks "all-visible" (every row on it is visible to everyone). The UPDATE wrote new row
  versions, so those pages lost the mark and Postgres had to check the table for them. 2,400 =
  1,200 old + 1,200 new index entries: `status` is in the index, so each update adds a new index
  entry too (no "HOT" update). Pages read jumped from 103 to 2,504.
- **C2: VACUUM** cleaned the old versions and set the marks again → 0 heap fetches, 104 pages. In
  production **autovacuum** does this in the background; on a hot show (many bookings per second)
  heap fetches will be > 0 between vacuums, so the covering index helps less exactly when it is
  busiest. Tuning autovacuum for `show_seats` is a Phase 5 item.
- **The UPDATE hit 1,200 seats, not 500 as the script first said:** `row_label < 'K'` compares
  TEXT, so `AA..AN` count as "less than K" too: 10 + 14 rows × 50. The same trap the seat map
  avoids with `length()`, caught by accident in our own drill script (comment fixed).
- **D: Seq Scan is correct here.** The table has 40 rows on 1 page; reading that page is cheaper
  than using the primary-key index. With thousands of shows the planner switches to the PK index.
  0.03 ms either way.

### 8.3 Decision (ADR-017 point 6): KEEP the covering index
| For | Against (recorded trade-offs) |
|---|---|
| 28x fewer pages, about 2x faster for a 5,000-seat map | bigger than the table itself (4,027 vs 2,858 pages): it copies `id`, `status`, `price_minor` |
| Seat maps are read far more often than seats change | every seat status change writes a new entry into this index (no HOT updates): more write work in P1-T7 |
| | its key columns repeat the unique index; a later option is ONE unique index with `INCLUDE (id, status, price_minor)` to save ~2,000 pages. Revisit with P1-T7 write measurements |

**Interview line:** "The seat-map query is served by a covering index: Index Only Scan, 103
pages instead of 2,910. It only stays index-only while VACUUM keeps the visibility map current;
right after 1,200 bookings it needed 2,400 heap fetches until vacuum ran."

## Q9. Card and quiz (2026-12-29)

Card `docs/playbook/seat-map-query.md` drafted by Claude from the real results; learner: "card OK".

### Quiz (step 7), learner answers below
1. A buyer's browser sends `If-None-Match: "7"` and the show's version is 7. Which SQL statements
   run, and what does the server send back?
2. Why is the seat-map version bumped in the **same transaction** as the seat change? What goes
   wrong if it is done in a separate one?
3. In the EXPLAIN drill, the plan with the covering index read 103 pages and the one without read
   2,910. What did Postgres have to do in the second case that it skipped in the first?
4. Right after 1,200 seats were booked, the Index Only Scan showed `Heap Fetches: 2400`. Why, and
   what brought it back to 0?
5. Why does the seat-map endpoint live in the catalog module, while the seat query lives in the
   booking module? What would break if booking asked catalog "is this show visible?"

### Quiz answers (the learner asked Claude to answer, 2026-12-29)

**1. `If-None-Match: "7"` and the version is 7.**
Two statements run: (1) show JOIN event, to check visibility; (2) `SELECT version FROM
show_seat_maps WHERE show_id = ?` → 7. The client's ETag matches, so the server answers
**304 Not Modified** with `ETag: "7"` and **no body**. The 5,000-seat query never runs; the
browser reuses its saved copy.
*Interview line:* "An unchanged seat map costs two tiny queries and an empty 304."

**2. Same transaction for the version bump.**
A transaction is all-or-nothing: seat change and `version + 1` commit together or neither does.
In separate transactions a crash (or error) between the two can leave the seat BOOKED but the
version unchanged. Every client holding the old ETag then keeps getting **304 for a stale map**,
and buyers keep clicking a seat that is already taken, until some other change bumps the
version. The reverse (version bumped, seat change rolled back) only costs one needless reload.
*Interview line:* "The version is the map's promise 'nothing changed'; it must commit with the
change or the promise is a lie."

**3. 103 pages vs 2,910.**
Without the covering index Postgres used the unique index only to **find** the 5,000 seats, then
had to **open the table** to read `status`, `price_minor` and `id`, which are not in that index.
This show's seats were spread over 2,857 of the 2,858 table pages, so it read almost the whole
table (Bitmap Heap Scan), then sorted. With the covering index all needed columns are in the
index itself (Index Only Scan), grouped by show, in 103 pages; the table is never touched.
*Analogy:* the phone book that prints the address next to the name, versus looking up the
address in a second book for every name.

**4. `Heap Fetches: 2400` after 1,200 bookings.**
An Index Only Scan can skip the table only for pages the **visibility map** marks
"all-visible" (every row on the page is visible to every transaction). An UPDATE in Postgres
writes a **new row version** and leaves the old one, so the changed pages lose that mark, and
Postgres must visit the table to check which version each index entry may show. Because `status`
is part of the index, each update also added a new index entry: 1,200 old + 1,200 new = 2,400
fetches. **VACUUM** removed the dead old versions and set the all-visible marks again → 0 heap
fetches, 104 pages. In production **autovacuum** does this in the background.

**5. Endpoint in catalog, query in booking.**
Each module owns its data: catalog owns events and shows and the rule "who may see a DRAFT";
booking owns `show_seats` and `show_seat_maps`. Catalog already depends on booking
(`SeatInventory` creates seats when a show is scheduled), so catalog calls booking's public
`SeatMapReader` too: the arrow goes **one way, catalog → booking**. If booking asked catalog
"is this show visible?", each module would depend on the other: a **cycle**. Cycles make the
modules impossible to change, test or split apart independently (Phase 4 turns modules into
services), and the Spring Modulith check planned for Phase 3 rejects them.
*Interview line:* "Dependencies between modules go one way; the module that owns the rule owns
the endpoint and calls the other module's public facade."
