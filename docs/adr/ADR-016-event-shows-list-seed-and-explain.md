# ADR-016: Shows of an event, the catalog seed, and EXPLAIN evidence for indexes

- **Status:** Accepted
- **Date:** 2026-12-27
- **Task:** P1-T5 part 5c (Catalog read side)

## Context

ADR-012 moved `GET /events/{id}/shows` (SPEC 6: "public / owner") to P1-T5, including the rule
for shows of a DRAFT event. SPEC P1-T5 also asks for a seed of about 2,000 events and 5,000 shows
and for `EXPLAIN` before and after each index (SPEC 5.2: "each index gets an EXPLAIN before/after
in its playbook card"). SPEC 7.2: lists that can grow use a keyset cursor. SPEC 7.8: a
query-count assertion helper for list endpoints.

Learner's choice (2026-12-27): "go with recommendations".

## Decision

1. **Visibility:** same rule as the event detail (ADR-013). PUBLISHED and CANCELLED events: anyone.
   DRAFT: owner or ADMIN only; everyone else gets 404, exactly like an unknown id.
2. **Which shows:** upcoming (`starts_at >= now`), **every status** including CANCELLED (a buyer
   must see "cancelled", not a show that silently disappeared). Sorted by `starts_at`, then `id`.
3. **Pagination:** keyset cursor as in ADR-015 (opaque base64url of `starts_at` and `id`), limit
   1-50, default 20; bad limit or cursor → 400 `VALIDATION_FAILED`. A long-running show can have
   hundreds of dates, so the list can grow.
4. **Item:** `showId, startsAt, endsAt, salesOpenAt, status, venue {id, name, city, timezone},
   prices [{tier, priceMinor, currency}]`, prices cheapest first.
5. **Queries:** constant 3 per page, whatever the limit: (1) the event, for the visibility check;
   (2) the page of shows joined to their venues (DTO projection); (3) the prices of all shows of
   the page in one `WHERE show_id IN (...)`. An empty page skips (3). Asserted for 5, 20, 50.
6. **Test helper:** `QueryCounter` in `support` replaces the repeated Hibernate `Statistics` code
   (SPEC 7.8).
7. **Seed:** plain SQL `scripts/seed/catalog-seed.sql` with `generate_series` and `setseed`
   (repeatable): about 50 venues in 10 cities, 2,000 events (mostly PUBLISHED), 5,000 shows with
   prices; run with `psql` against the local compose database, never by Flyway.
8. **No seats for seeded shows:** the seed is catalog-only; seat maps are P1-T6. Seeded shows
   break the "a show has its seats" invariant on purpose; the seed is for local measurement only.
9. **EXPLAIN evidence:** a script runs each catalog query with and without each index using
   `BEGIN; DROP INDEX …; EXPLAIN (ANALYZE, BUFFERS) …; ROLLBACK;`. Results go into the
   `indexing-basics` card, not into CI tests (plans depend on statistics and versions).
10. **`venues(city)`:** decided from the EXPLAIN evidence, recorded in the card.

## Alternatives considered

| Option | Why not |
| --- | --- |
| Shows of a DRAFT visible to anyone | leaks unpublished plans (ADR-013) |
| Only SCHEDULED/ON_SALE shows | a cancelled date silently vanishes; buyers get confused |
| No pagination (all shows) | unbounded response for long runs; breaks SPEC 7.2 |
| One SQL with `json_agg` for prices | 1 query instead of 3, but SQL-built JSON is harder to read and test; 3 constant queries meet the acceptance rule |
| Prices via lazy loading + `default_batch_fetch_size` | works (1 + ⌈N/50⌉) but depends on a setting; explicit batch is clearer |
| Flyway migration or Java seeder | Flyway would ship fake data to production; Java is slower and more code |
| CI test asserting "uses an index" | flaky: the planner's choice depends on row counts and statistics |

## Consequences

- `GET /api/v1/events/*/shows` becomes public in `SecurityConfig`; the POST stays organizer/admin.
- The seed must be re-runnable: it deletes its own rows first (marked by a seed-only organizer id).
- Index decisions for the catalog are evidence-based and written down, including the ones not added.
