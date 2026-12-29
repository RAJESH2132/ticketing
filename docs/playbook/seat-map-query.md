# Seat Map Query

## 1. What and Why

- **What:** `GET /api/v1/shows/{id}/seats` returns every seat of one show, grouped
  **section → row → seat**, each with its id, status (AVAILABLE, HELD, BOOKED) and price. It is
  read with **one SQL query** (a DTO projection served by a **covering index**), grouped in Java
  in one pass, and protected by an **ETag** taken from a per-show version number.
- **Why it exists here:** the seat map is the screen buyers stare at and refresh while choosing.
  SPEC P1-T6: "a 5,000-seat show returns in one query"; ETag from a show-level version (ADR-017).
- **Production failures it prevents:**
  - a hot on-sale where thousands of buyers poll the map every few seconds and each poll loads
    5,000 rows (or worse, one query per section/row) → database CPU at 100%;
  - row "AA" appearing between rows "A" and "B" in a big hall → buyers pick the wrong seat;
  - a stale map served with 304 after a booking → buyers click seats that are already taken.

## 2. Minimal How

1. **One flat, sorted query** (`JpaSeatMapReader.read`), JPQL constructor projection:

   ```java
   SELECT new com.ticketing.booking.internal.application.SeatMapRow(
       s.id, s.sectionName, s.rowLabel, s.seatNumber, s.status, s.priceMinor)
   FROM ShowSeat s
   WHERE s.showId = :showId
   ORDER BY s.sectionName, length(s.rowLabel), s.rowLabel, s.seatNumber
   ```

   `length()` first: as text `AA < B`; by length then text: A..Z, AA, AB.
2. **Group in one pass** (`group(rows)`): new section when `sectionName` changes, new row when
   `rowLabel` changes (reset the row on a new section). No searching, no extra queries.
3. **Covering index** (V11): every column the query reads is in the index, so Postgres never
   opens the table.

   ```sql
   CREATE INDEX ix_show_seats_map
       ON show_seats (show_id, section_name, row_label, seat_number)
       INCLUDE (id, status, price_minor);
   ```

4. **Show-level version** (`show_seat_maps (show_id PK, version)`, booking module): created with
   the seats (version 0) in the same transaction; every seat change does `version + 1` in **the
   same transaction** (P1-T7).
5. **Request order** (`SeatMapQueryService.get`), 3 statements for a 200, 2 for a 304:
   1. show JOIN event → visibility (DRAFT only for owner/admin; else 404, ADR-013);
   2. `SELECT version` → ETag `"<version>"`; equal to `If-None-Match` → **304, stop**;
   3. the seat query → 200 with `ETag`.
6. **Module direction stays one way:** catalog owns the endpoint and visibility; booking exposes
   `SeatMapReader` + `SeatMap` (public records, status as `String`). Booking never imports catalog.

## 3. How It Breaks

| Failure | What you'd see |
| --- | --- |
| One query per section or row (N+1) | statements grow with the hall: 1 + 600 for 20 sections × 30 rows; slow under load; sections read at different moments disagree |
| Sorting `row_label` as plain text | row AA shown between A and B (we even hit this in our own drill script: `row_label < 'K'` matched AA..AN, 1,200 seats instead of 500) |
| Loading `ShowSeat` entities instead of a projection | 5,000 managed entities + snapshots per request; memory and GC pressure |
| ETag = hash of the body | the 5,000-row query runs on every request; 304 saves bytes only |
| Seat changed but version not bumped (or bumped in another transaction) | clients keep getting 304 for a stale map; a crash between the two commits makes it permanent |
| Version read **after** the seats | a booking in between pairs old seats with a new ETag → the client never refetches the change |
| Covering index without VACUUM | Index Only Scan turns into many heap fetches: 2,400 heap fetches and 2,504 pages right after 1,200 bookings |
| Booking module asking catalog for visibility | module cycle (catalog → booking → catalog); breaks the Phase 3 Modulith check and any later split |

## 4. How To Handle

| Failure | Guard | Proven by |
| --- | --- | --- |
| N+1 | one projection query, grouping in Java | `should_returnFiveThousandSeatsInThreeStatements_when_mapIsFetched` (exactly 3 statements, `QueryCounter`) |
| Text sort | `ORDER BY ..., length(row_label), row_label, ...` | `should_putRowAaAfterRowZ_when_sectionHasMoreThan26Rows` (28-row hall) |
| Entities | `SELECT new SeatMapRow(...)` | code review; no `ShowSeat` loaded on the read path |
| Hash ETag | per-show version, checked before the big query | `should_skipTheSeatQuery_when_mapIsNotModified` (exactly 2 statements on a 304) |
| Version not bumped | bump in the same transaction as the seat change (ADR-017 consequences); P1-T7 test | `should_showNewStatusesAndANewEtag_when_seatsAreHeldAndBooked`, `should_return200WithTheNewMap_when_ifNoneMatchIsAnOldEtag` |
| Read order | version first, then seats (comment in `SeatMapQueryService`) | reasoning in ADR-017 point 4 |
| Heap fetches | autovacuum (tuning for `show_seats` is a Phase 5 item) | drill C1/C2 below |
| Module cycle | controller in catalog, `SeatMapReader` facade in booking | `ModuleBoundaryTest` |

## 5. How To Check

```powershell
# the tests
./mvnw -pl apps/ticketing-app -am test "-Dtest=SeatMapIntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"
# the EXPLAIN drill (after catalog-seed.sql, app started once so V11 ran)
Get-Content scripts/seed/explain-seat-map.sql -Raw | docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > $env:TEMP\explain-seats.txt
# by hand, with the app running
curl -i http://localhost:8080/api/v1/shows/<showId>/seats
curl -i -H 'If-None-Match: "0"' http://localhost:8080/api/v1/shows/<showId>/seats
```

In a plan, read: the scan node (Index Only Scan vs Bitmap Heap Scan), `Heap Fetches`,
`Buffers: shared hit=` (8 KB pages), the Sort node, `Execution Time`.

### 5a. Evidence (2026-12-28 / 29)

- **Red first:** `SeatMapIntegrationTest` 20 run, 16 failures + 3 errors (401: URL not public yet;
  `relation "show_seat_maps" does not exist`); role matrix 4 red (new SEAT_MAP row).
- **Green:** full `./mvnw clean verify`: 407 run, 0 failures, 3 skipped, Spotless clean,
  Checkstyle 0, BUILD SUCCESS. 5,000-seat arena: **3 statements** for a 200, **2** for a 304.
- **EXPLAIN** on 200,000 seats (40 shows × 5,000), one show's map:

  | Run | Plan | Pages | Time |
  | --- | --- | --- | --- |
  | A. with `ix_show_seats_map` | Index Only Scan, Heap Fetches 0, Incremental Sort | **103** | 11.4 ms |
  | B. without it | Bitmap Index Scan (unique index) → Bitmap Heap Scan, 2,857 table pages → Sort | **2,910** | 19.9 ms |
  | C1. right after 1,200 seat updates | Index Only Scan, **Heap Fetches 2,400** | 2,504 | 16.9 ms |
  | C2. after `VACUUM` | Index Only Scan, Heap Fetches 0 | 104 | 12.1 ms |
  | D. version lookup (304 path) | 1-page table | 1 | 0.03 ms |

  Sizes: table 2,858 pages, covering index 4,027, unique index 2,054.
  In A the scan is ~1.5 ms; the rest is the `length(row_label)` sort, done as an
  **Incremental Sort** (already ordered by section, so 3 small sorts instead of one big one).

### 5b. Break-it drills

1. **No covering index** (2026-12-29): dropped inside `BEGIN … ROLLBACK`. Prediction: the table
   is read. Actual: Bitmap Heap Scan over 2,857 of 2,858 pages, 2,910 buffers vs 103 (28x).
   Cause: `status`, `price_minor`, `id` only live in the table. Undone by `ROLLBACK`.
2. **Stale visibility map** (2026-12-29): updated 1,200 seats. Prediction: heap fetches > 0.
   Actual: 2,400 (1,200 old + 1,200 new index entries; `status` is in the index, so no HOT update).
   `VACUUM` → 0. Undone by setting the seats back to AVAILABLE.
3. **Text sort trap, by accident** (2026-12-29): the drill's own `row_label < 'K'` updated 1,200
   seats instead of the 500 the comment promised, because `'AA' < 'K'` as text. Same bug the
   seat map avoids with `length()`. Comment fixed.
4. **Wrong order and stale ETag** are guarded by tests (sections 3, 4) instead of manual drills.

## 6. Trade-offs

| Choice | Cost | Alternative and why not |
| --- | --- | --- |
| Covering index | bigger than the table (4,027 vs 2,858 pages); every seat status change also writes into it (no HOT updates) | no index: 28x more pages read per map; merging it into the unique index (`UNIQUE ... INCLUDE (...)`) would save ~2,000 pages: revisit with P1-T7 write numbers |
| Sort by `length(row_label)` in SQL | a Sort step the index cannot skip (~9 ms of 11) | store a numeric `row_index` column and index it: no sort, but a schema change; or sort in Java |
| Per-show version table | one extra row update per booking; on a hot show every booking updates the same row | hash ETag (query always runs); `sum(version)` (reads 5,000 index entries even for a 304) |
| 3 statements, not 1 | 2 extra tiny queries | one combined query would mix catalog and booking tables and lose the cheap 304 |
| Whole map in one response | ~300 KB JSON for 5,000 seats | per-section endpoints: more round trips; Phase 2 adds a 5 s Redis cache instead |

## 7. Interview Line

**30 seconds:** The seat map returns all seats of a show, grouped by section and row, with one
SQL query: a projection served by a covering index, so Postgres reads 103 index pages instead of
2,910 table pages. Grouping happens in Java in a single pass over sorted rows. Each show has a
version number bumped in the same transaction as any seat change; it is the ETag, so an
unchanged map costs one tiny lookup and a 304, and the big query never runs.

**3 minutes:**
1. **Mechanism:** visibility check (show JOIN event, 404 for drafts), version lookup, then one
   `SELECT new SeatMapRow(...)` ordered by section, `length(row_label)`, label, seat; grouped in
   one pass. 3 statements for 200, 2 for 304, asserted in tests for 5,000 seats.
2. **Index:** covering index `(show_id, section, row, seat) INCLUDE (id, status, price)` → Index
   Only Scan, 103 vs 2,910 pages, ~2x faster. The remaining time is the sort for `length()`.
3. **What I saw fail:** right after 1,200 bookings the Index Only Scan needed 2,400 heap fetches
   until VACUUM refreshed the visibility map; and text ordering put AA before B (it even bit my
   own drill script).
4. **Trade-offs:** the index is bigger than the table and makes every booking write more; the
   version row is a hot spot on a popular show. ETag from a hash was rejected because it never
   saves the query.
5. **At larger scale:** a 5 s Redis cache keyed by show + version (Phase 2), push updates over
   WebSocket/SSE instead of polling, a numeric row index to drop the sort, tuned autovacuum for
   `show_seats`, and possibly merging the covering and unique indexes.
