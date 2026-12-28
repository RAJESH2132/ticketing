# ADR-015: Public event list: one projection query, filters on shows, keyset cursor

- **Status:** Accepted
- **Date:** 2026-12-26
- **Task:** P1-T5 part 5b (Catalog read side)

## Context

SPEC 6: `GET /events` is public with filters `q, city, category, from, to`, cursor, `limit` (max
50) and `sort`. SPEC 7.2: keyset pagination with an opaque base64 cursor, `{items, nextCursor}`,
default 20, max 50. SPEC P1-T5 accept: "list endpoints run a constant, small number of queries
regardless of page size (asserted)". The N+1 drill (notes Q6) showed 1 + N queries for the naive
entity approach. The spec does not say which events are listed, what an item contains, or how
`city`/`from`/`to` (facts of shows and venues, not of events) apply.

Learner's choice (2026-12-26): "go with recommendations".

## Decision

1. **Listed:** PUBLISHED events with at least one upcoming show (status SCHEDULED or ON_SALE).
2. **Item:** `id, title, category, nextShow {showId, startsAt, venueName, city, timezone}`, where
   `nextShow` is the soonest show that matches the filters.
3. **Filters:** `q` full-text on `search_vector` (`websearch_to_tsquery('english', q)`);
   `category` exact; `city`, `from` (default: now), `to` apply to shows: an event is listed if one
   of its shows matches.
4. **Sort:** `date` (default): next matching show's `starts_at`, then `id`. `relevance`: only with
   `q`, `ts_rank` descending, then `id`. Other values, or `relevance` without `q` → 400.
5. **Cursor:** opaque base64 of the last item's sort key and id, tagged with the sort; malformed,
   tampered or other-sort cursor → 400 `VALIDATION_FAILED`. `limit` 1-50, default 20, else 400.
   Fetch `limit + 1` rows to know whether a next page exists.
6. **One query:** native SQL run through Hibernate (so `Statistics` counts it), built from only the
   filters present, returning a DTO projection; a `LATERAL` subquery picks each event's next
   matching show and joins its venue. No entities are loaded.
7. **Tests:** exactly 1 SQL statement per page for limit 5, 20 and 50 (count, not time: ADR-014);
   pagination stable under inserts; filter combinations; drafts, cancelled events, past and
   cancelled shows never listed.
8. **Security:** `GET /api/v1/events` `permitAll`; an invalid token is still 401 (ADR-013).
9. **Safety net:** `spring.jpa.properties.hibernate.default_batch_fetch_size: 50` (SPEC 7.8).

## Alternatives considered

| Option | Why not |
| --- | --- |
| Entities + lazy loading | N+1 (drill: 51 queries for 50 rows) |
| Fetch join of events and shows | loads every show of every event; collection fetch + pagination is done in memory by Hibernate |
| Offset pagination | slow deep pages; duplicates/skips under inserts |
| JdbcTemplate for the query | works, but bypasses Hibernate `Statistics`, which the query-count tests use |
| List events without upcoming shows | nothing to buy; clutters the public list |

## Consequences

- `city` filtering joins venues; its index (and the EXPLAIN for the list query) is part 5c.
- Relevance ranks are floats; the cursor stores the rank as returned by Postgres, so paging is
  stable as long as the data does not change between pages (acceptable for search results).
