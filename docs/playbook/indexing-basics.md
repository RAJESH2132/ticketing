# Indexing Basics (with EXPLAIN evidence)

## 1. What and Why

- **What:** an index is a separate, sorted structure (B-tree by default; GIN for full-text) that
  lets Postgres jump to matching rows instead of reading the whole table. **EXPLAIN** shows the
  plan the database picked; `EXPLAIN (ANALYZE, BUFFERS)` runs it and shows real time and pages.
- **Plan nodes to recognise:** `Seq Scan` (read every page), `Index Scan` (follow the index to each
  row), `Bitmap Index Scan` + `Bitmap Heap Scan` (collect matches, then read pages in order; many
  matches, and always for GIN), `Index Only Scan` (the index has every needed column).
- **The planner chooses by estimated cost** from statistics. On a small table, or when many rows
  match, a Seq Scan is often the right choice even if an index exists.
- **Every index costs:** each INSERT/UPDATE also updates every index; disk; memory (shared
  buffers). An index must earn its place with evidence (SPEC 5.2: "each index gets an EXPLAIN
  before/after in its playbook card").
- **Production failure it prevents:** a filter that's fast on 100 rows in development does a
  Seq Scan per request on millions of rows in production; worst when the query runs **inside a
  loop** (a `LATERAL` subquery, an N+1), where the database CPU goes to 100% and every endpoint
  slows down.

## 2. Minimal How

Catalog indexes (Flyway V8, V10):

```sql
CREATE INDEX ix_shows_event_starts ON shows (event_id, starts_at);        -- V8
CREATE INDEX ix_events_search_vector ON events USING gin (search_vector); -- V10
CREATE INDEX ix_events_status_category ON events (status, category);      -- V10
```

Measuring without dropping anything (Postgres DDL is transactional):

```sql
BEGIN;
DROP INDEX ix_shows_event_starts;
EXPLAIN (ANALYZE, BUFFERS) SELECT …;
ROLLBACK;                                  -- the index is back
```

Realistic volume first: `scripts/seed/catalog-seed.sql` (2,000 events, 5,000 shows, repeatable,
ends with `VACUUM ANALYZE`), then `scripts/seed/explain-catalog.sql` (5 experiments).

Composite index rule: `(event_id, starts_at)` serves `WHERE event_id = ?` and
`WHERE event_id = ? AND starts_at >= ?` (and the FK), **not** `WHERE starts_at >= ?` alone:
the leftmost column must be used.

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| missing index under a loop | `Seq Scan … loops=1696` and huge `Buffers` (drill #4: 145,930 pages, 1.77 s) |
| stale statistics after a bulk load | estimated `rows=` far from actual; odd plan choices |
| GIN pending list after a bulk load | full-text search ignores the GIN index (Seq Scan) until VACUUM/autovacuum (drill, 2026-12-28) |
| low selectivity (value matches many rows) | index used but reads every page anyway (`Heap Blocks: exact=74` of 74) or ignored |
| function or cast on the column | `lower(city) = …` can't use an index on `city` |
| wrong column order in a composite | index unused for queries on the second column alone |
| too many indexes | slower writes, more WAL, bigger backups, cache pressure; `pg_stat_user_indexes.idx_scan = 0` |
| `DROP INDEX` trick on a shared DB | it locks the table until ROLLBACK: local only |

## 4. How To Handle

| Failure | Fix | Proof |
| --- | --- | --- |
| loop without index | index the join/filter column of the inner query | drill #4: 1,771 → 12.7 ms |
| stale stats / GIN pending list | `VACUUM ANALYZE` after bulk loads (the seed does) | drill: after `VACUUM events`, `Bitmap Index Scan on ix_events_search_vector` |
| index that doesn't pay | don't add it; write the decision down | drill #5: `venues(city)` not added |
| unsure if the index works | `SET enable_seqscan = off;` and compare costs | (technique, notes Q9.3) |
| unused indexes over time | check `pg_stat_user_indexes`; drop ones with `idx_scan = 0` | Phase 5 |

## 5. How To Check

- `EXPLAIN (ANALYZE, BUFFERS) <query>`: read node names, `rows=` estimated vs actual,
  `Buffers: shared hit/read`, `loops=`, `Execution Time`.
- `\di+ events` in psql: indexes and sizes.
- `SELECT relname, indexrelname, idx_scan FROM pg_stat_user_indexes ORDER BY idx_scan;`
- Run the drill: see the commands at the top of `scripts/seed/explain-catalog.sql`.

### 5a. Evidence (learner's local stack, Postgres 18.7, 2026-12-28)

Tables: events 2,000 rows / 74 pages, shows 5,000 / 85 pages, venues 50 / 1 page.

| # | Query | WITHOUT index | WITH index | Pages | Time |
| --- | --- | --- | --- | --- | --- |
| 1 | full-text "jazz" (195 rows) | Seq Scan | Seq Scan (pending list) → after `VACUUM`: Bitmap Index Scan | 74 → 74 | 1.15 → 0.72 ms |
| 2 | PUBLISHED + COMEDY (266 rows) | Seq Scan | Bitmap Heap Scan | 74 → 76 | 0.44 → 0.39 ms |
| 2c | CANCELLED + COMEDY (13 rows) | | Bitmap Heap Scan | 14 | 0.14 ms |
| 3 | shows of one event, LIMIT 21 | Seq Scan + Sort | Bitmap Heap Scan + Sort | 89 → 13 | 0.86 → 0.46 ms |
| 4 | **public list, city=Pune (LATERAL × 1,696)** | Seq Scan on shows × 1,696 | Index Scan × 1,696 | **145,930 → 7,216** | **1,771 → 12.7 ms** |
| 5 | venues city=Pune | Seq Scan | trial index ignored: Seq Scan | 1 → 1 | 0.03 ms |

Key lines from #4 without the index:

```
->  Seq Scan on shows s  (actual time=0.365..0.857 rows=2.12 loops=1696)
      Rows Removed by Filter: 4998
      Buffers: shared hit=144160
JIT: … Total 96.519 ms
Execution Time: 1770.951 ms
```

and with it:

```
->  Index Scan using ix_shows_event_starts on shows s  (rows=2.10 loops=1696)
      Index Cond: ((event_id = e.id) AND (starts_at >= now()))
Execution Time: 12.711 ms
```

**Decisions:**

| Index | Keep? | Why |
| --- | --- | --- |
| `shows (event_id, starts_at)` | **yes** | 139× on the public list (inner loop), 7× fewer pages on shows of an event; also serves the FK |
| GIN `events (search_vector)` | **yes** | the only way full-text search scales; about even at 2,000 rows (matches spread over 71 of 74 pages), wins on big tables and rare words |
| `events (status, category)` | **yes, watch it** | helps rare combinations (14 pages vs 74); useless for common ones; re-check `idx_scan` in Phase 5 |
| `venues (city)` | **no** | 1-page table; planner ignores it; it would only cost writes. Revisit at thousands of venues |

### 5b. Break-it drills

1. **Drop each index, compare plans** (learner, 2026-12-28): `explain-catalog.sql`, 5
   experiments, results in 5a. No predictions written. Biggest effect where the query runs in a
   loop (#4).
2. **GIN index ignored after the seed** (learner + Claude, 2026-12-28): hypothesis: the GIN
   pending list (fastupdate) holds all 2,000 new entries, so the planner prices the index as
   expensive. One experiment: `VACUUM events;` then the same EXPLAIN → `Bitmap Index Scan on
   ix_events_search_vector`. Confirmed. Fix: the seed now ends with `VACUUM ANALYZE` (re-tested on
   a fresh container with one seed run: index used at once).

## 6. Trade-offs

| Choice | Good | Costs |
| --- | --- | --- |
| B-tree on the filter/sort columns | fast equality, ranges, ORDER BY | write cost, disk |
| composite `(a, b)` | serves `a` and `a + b`, and ordering by `b` within `a` | useless for `b` alone; column order is a design decision |
| GIN for full-text | `@@` searches without scanning | larger, slower writes, pending list after bulk loads |
| partial index (`WHERE status = 'PENDING'`) | small, only the rows you query | only for that predicate (used later for bookings) |
| covering index (`INCLUDE (…)`) | Index Only Scan, no table visits | bigger index (planned for the seat map, P1-T6) |
| no index | cheapest writes | Seq Scans; fine for tiny tables |

## 7. Interview Line

**30 seconds:** "I add an index only with EXPLAIN evidence. I seeded 2,000 events and 5,000 shows
and compared plans with and without each index, dropping them inside a transaction and rolling
back. The big win was the index on shows (event_id, starts_at): the public list runs a lateral
subquery once per event, and without the index that's a full scan of shows 1,700 times, 1.8 s;
with it, 13 ms. I also decided not to index venue city, because the table is one page and the
planner ignored the index anyway."

**3 minutes:**
1. **Reading plans:** Seq Scan vs Index Scan vs Bitmap scans; compare estimated and actual rows,
   pages read (`Buffers`), and `loops`.
2. **Loops multiply:** a missing index inside a nested loop is the most expensive mistake:
   145,930 pages vs 7,216.
3. **Selectivity:** an index on status + category helps rare combinations (14 pages) and does
   nothing for common ones (76 vs 74): the planner is right to scan.
4. **A real surprise:** right after a bulk load full-text search ignored the GIN index; the cause
   was GIN's pending list, fixed by VACUUM. ANALYZE refreshes statistics; VACUUM also cleans up.
5. **Cost and scale:** every index slows writes, so I write down the ones I didn't add, check
   `pg_stat_user_indexes` for unused ones, and for the event list at millions of rows I'd store a
   `next_show_at` column with its own index.
