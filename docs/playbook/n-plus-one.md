# The N+1 Query Problem

## 1. What and Why

- **What:** code loads a list of N things with **1** query, then for each of them touches a lazy
  relation, causing **N** more queries: 1 + N in total. The code looks innocent (a loop over a
  list); the cost is hidden in the ORM.
- **Why it matters here:** SPEC P1-T5 accept: "list endpoints run a **constant, small** number of
  queries regardless of page size (asserted)". Page size 50 must cost the same as page size 5.
- **Analogy:** asking a librarian for a list of 50 books, then walking back to the desk 50 times to
  ask for each book's author, instead of asking for "the 50 books with their authors" once.
- **Production failure it prevents:** an endpoint fine in development (5 rows, 6 queries, 6 ms)
  becomes slow in production (500 rows → 501 queries; at ~1 ms per round trip that's half a
  second of pure network chatter), and it holds a database connection the whole time, so under
  load the pool runs dry and everything slows.

## 2. Minimal How

Four fixes, from this project:

1. **Fetch join** (load parent + children in one SQL):

   ```java
   select distinct v from Venue v left join fetch v.sections where v.id in :ids
   ```

2. **DTO projection** (best for read APIs; no entities): one native query for the public list
   (`EventListRepository`, a `LATERAL` subquery picks each event's next show and joins its venue);
   one JPQL constructor projection for shows of an event:

   ```java
   SELECT new com.ticketing.catalog.internal.infra.EventShowRow(
       s.id, s.startsAt, …, v.name, v.city, v.timezone)
   FROM Show s JOIN Venue v ON v.id = s.venueId WHERE s.eventId = :eventId …
   ```

3. **Batch the children by hand** when joining would break pagination: prices of a whole page in
   one `WHERE s.id IN :showIds`, grouped in Java (`EventQueryService.pricesOf`). Joining prices
   into the page query would multiply rows (3 prices = 3 rows per show) and `LIMIT 21` would count
   price rows, not shows.
4. **Safety net:** `hibernate.default_batch_fetch_size: 50`: lazy loads are grouped into
   `IN (… up to 50 ids …)`, so a forgotten loop costs 1 + ⌈N/50⌉.

And the guard: **assert the statement count** in the test (`QueryCounter`):

```java
Counted<HttpResponse<String>> page =
    QueryCounter.count(entityManagerFactory, () -> list("city=" + enc(city) + "&limit=" + limit));
assertThat(page.statements()).as("SQL statements for one page").isEqualTo(1);
```

## 3. How It Breaks

| Failure | What you see |
| --- | --- |
| lazy relation touched in a loop | statement count = 1 + N (drill: 6 / 21 / 51 for N = 5 / 20 / 50) |
| fetch join of a collection + pagination | Hibernate warns `HHH90003004: firstResult/maxResults specified with collection fetch; applying in memory`: it loads **all** rows and pages in Java |
| two collection fetch joins at once | `MultipleBagFetchException` (two `List` bags), or a cartesian product (rows = A × B) with `Set`s |
| Jackson serializing entities | N+1 during rendering (if OSIV on) or `LazyInitializationException` (OSIV off) |
| batch fetching relied on as "the fix" | still grows: N = 500 → 11 statements; plus whole entities loaded |

## 4. How To Handle

| Failure | Fix | Proof |
| --- | --- | --- |
| 1 + N on a list | DTO projection (lists) or fetch join (one aggregate) | `EventListIntegrationTest.should_runExactlyOneSqlStatement_whateverThePageSize` (1 for 5/20/50) |
| children per row of a paginated list | page query first, then one `IN (…)` for the page's children | `EventShowsIntegrationTest.should_runExactlyThreeSqlStatements_whateverThePageSize` (3 for 5/20/50) |
| collection fetch join + paging | don't: page ids first, or project | (design rule, ADR-015 alternatives) |
| a new N+1 creeping in later | a query-count assertion in every list test (SPEC 7.8) | `QueryCounter` used in 3 test classes |
| forgotten lazy loop somewhere | `default_batch_fetch_size: 50` | drill run 2: 51 → 2 |

## 5. How To Check

- In tests: `QueryCounter.count(emf, () -> call)` → `statements()`.
- Locally: `logging.level.org.hibernate.SQL=debug` and count the lines for one request.
- In production: per-endpoint DB time and query counts from tracing (Phase 2 observability).

### 5a. Evidence (2026-12-26 / 27)

| Way | N = 5 | N = 20 | N = 50 | Grows with N? |
| --- | --- | --- | --- | --- |
| lazy loop (naive) | 6 | 21 | 51 | yes, 1 + N |
| batch fetching 50 | 2 | 2 | 2 | slowly, 1 + ⌈N/50⌉ |
| fetch join | 1 | 1 | 1 | no |
| `GET /events` (projection) | 1 | 1 | 1 | no (asserted) |
| `GET /events/{id}/shows` (projection + batched prices) | 3 | 3 | 3 | no (asserted) |

### 5b. Break-it drills

1. **Cause N+1 on purpose** (learner, 2026-12-26): `VenueNPlusOneDrillTest`, N venues with 2
   sections each, `findAllById` then `getSections().size()` per venue. Prediction (learner):
   naive 6 / 21 / 51, fetch join 1. Actual:

   ```
   DRILL N=5 naive=6 fetchJoin=1
   DRILL N=20 naive=21 fetchJoin=1
   DRILL N=50 naive=51 fetchJoin=1
   ```

   Exactly as predicted. Cause: each `getSections()` initializes one lazy collection with its own
   `SELECT … WHERE venue_id = ?`.
2. **Same code with batch fetching** (learner, 2026-12-26, `default_batch_fetch_size=50`):
   `naive=2` for N = 5, 20 and 50. Hibernate loads the sections of up to 50 venues already in the
   persistence context in one `IN (…)`. Kept as a safety net in `application.yml`.

## 6. Trade-offs

| Fix | Queries | Good | Costs |
| --- | --- | --- | --- |
| fetch join | 1 | full entities, simple | can't paginate a collection fetch in SQL; cartesian products with 2+ collections |
| `@EntityGraph` | 1 | same as fetch join, declared on the repository method | same limits; less visible in the query |
| DTO projection | 1 | only needed columns; no dirty checking; fastest | read-only; a record per screen |
| page + `IN (…)` for children | 2-3, constant | paginates correctly, children grouped in Java | a little more code |
| batch fetching | 1 + ⌈N/size⌉ | zero code change | still grows; whole entities |

## 7. Interview Line

**30 seconds:** "N+1 is when you load a list with one query and then the ORM runs one more query
per row for a lazy relation. I reproduced it: 50 venues cost 51 queries. For read APIs I use DTO
projections, so the public event list is exactly one SQL statement for page size 5, 20 or 50, and
a test asserts that count, so a regression fails the build."

**3 minutes:**
1. **Mechanism:** lazy proxies initialize one at a time; a loop over N parents fires N selects.
2. **Measured:** naive 6 / 21 / 51 for N = 5 / 20 / 50; fetch join 1; batch fetching 2 (but it
   grows: 1 + ⌈N/50⌉).
3. **Fixes I used:** a native projection with a `LATERAL` join for the event list (1 query); a JPQL
   constructor projection plus one `IN` query for the page's prices for shows (3 queries).
4. **Why not join prices in:** it multiplies rows and breaks `LIMIT`; a collection fetch join with
   paging makes Hibernate paginate in memory.
5. **Guard:** a `QueryCounter` test helper asserts statement counts for several page sizes;
   `default_batch_fetch_size` is the safety net for anything missed.
