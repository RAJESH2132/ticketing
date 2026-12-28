-- P1-T5 5c EXPLAIN drill (ADR-016, SPEC 5.2): each catalog index, WITHOUT and WITH it.
-- Run AFTER catalog-seed.sql, from the repo root:
--   Get-Content scripts/seed/explain-catalog.sql -Raw |
--     docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > $env:TEMP\explain.txt
--
-- "WITHOUT" uses a trick: Postgres DDL is transactional, so
--   BEGIN; DROP INDEX x; EXPLAIN ANALYZE ...; ROLLBACK;
-- shows the plan without the index, and ROLLBACK puts the index back. Nothing is really dropped.
-- (DROP INDEX locks the table until ROLLBACK: fine locally, never do this on a shared database.)
--
-- What to read in each plan: the node names (Seq Scan / Index Scan / Bitmap Heap Scan / Sort),
-- "rows=" (estimated vs actual), "Buffers: shared hit=" (8 KB pages read), "Execution Time".

\set ON_ERROR_STOP on
\pset pager off

-- The event with the most shows: used by experiments 3 and 4.
SELECT event_id AS busy_event FROM shows GROUP BY event_id ORDER BY count(*) DESC, event_id LIMIT 1
\gset
\echo busy_event = :busy_event

SELECT 'events' AS table_name, count(*) AS rows, pg_relation_size('events') / 8192 AS pages
  FROM events
UNION ALL SELECT 'shows', count(*), pg_relation_size('shows') / 8192 FROM shows
UNION ALL SELECT 'venues', count(*), pg_relation_size('venues') / 8192 FROM venues;

\echo
\echo '================ 1. Full-text search: GIN ix_events_search_vector ================'
\echo '---- 1a WITHOUT the index'
BEGIN;
DROP INDEX ix_events_search_vector;
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, title FROM events WHERE search_vector @@ websearch_to_tsquery('english', 'jazz');
ROLLBACK;
\echo '---- 1b WITH the index'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, title FROM events WHERE search_vector @@ websearch_to_tsquery('english', 'jazz');

\echo
\echo '================ 2. Filter by status and category: ix_events_status_category ================'
\echo '---- 2a WITHOUT the index, common values (PUBLISHED, COMEDY)'
BEGIN;
DROP INDEX ix_events_status_category;
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM events WHERE status = 'PUBLISHED' AND category = 'COMEDY';
ROLLBACK;
\echo '---- 2b WITH the index, common values (PUBLISHED, COMEDY)'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM events WHERE status = 'PUBLISHED' AND category = 'COMEDY';
\echo '---- 2c WITH the index, rare values (CANCELLED, COMEDY)'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM events WHERE status = 'CANCELLED' AND category = 'COMEDY';

\echo
\echo '================ 3. Shows of one event, soonest first: ix_shows_event_starts ================'
\echo '---- 3a WITHOUT the index'
BEGIN;
DROP INDEX ix_shows_event_starts;
EXPLAIN (ANALYZE, BUFFERS)
SELECT s.id, s.starts_at, v.name
FROM shows s JOIN venues v ON v.id = s.venue_id
WHERE s.event_id = :'busy_event' AND s.starts_at >= now()
ORDER BY s.starts_at, s.id
LIMIT 21;
ROLLBACK;
\echo '---- 3b WITH the index'
EXPLAIN (ANALYZE, BUFFERS)
SELECT s.id, s.starts_at, v.name
FROM shows s JOIN venues v ON v.id = s.venue_id
WHERE s.event_id = :'busy_event' AND s.starts_at >= now()
ORDER BY s.starts_at, s.id
LIMIT 21;

\echo
\echo '================ 4. The public list (GET /events?city=Pune): LATERAL needs ix_shows_event_starts ================'
\echo '---- 4a WITHOUT the index'
BEGIN;
DROP INDEX ix_shows_event_starts;
EXPLAIN (ANALYZE, BUFFERS)
SELECT e.id AS event_id, e.title, ns.starts_at, ns.venue_name
FROM events e
CROSS JOIN LATERAL (
  SELECT s.id AS show_id, s.starts_at, v.name AS venue_name, v.city
  FROM shows s JOIN venues v ON v.id = s.venue_id
  WHERE s.event_id = e.id AND s.status IN ('SCHEDULED', 'ON_SALE')
    AND s.starts_at >= now() AND v.city = 'Pune'
  ORDER BY s.starts_at, s.id LIMIT 1
) ns
WHERE e.status = 'PUBLISHED'
ORDER BY ns.starts_at, e.id
LIMIT 21;
ROLLBACK;
\echo '---- 4b WITH the index'
EXPLAIN (ANALYZE, BUFFERS)
SELECT e.id AS event_id, e.title, ns.starts_at, ns.venue_name
FROM events e
CROSS JOIN LATERAL (
  SELECT s.id AS show_id, s.starts_at, v.name AS venue_name, v.city
  FROM shows s JOIN venues v ON v.id = s.venue_id
  WHERE s.event_id = e.id AND s.status IN ('SCHEDULED', 'ON_SALE')
    AND s.starts_at >= now() AND v.city = 'Pune'
  ORDER BY s.starts_at, s.id LIMIT 1
) ns
WHERE e.status = 'PUBLISHED'
ORDER BY ns.starts_at, e.id
LIMIT 21;

\echo
\echo '================ 5. Should venues(city) get an index? (ADR-016 decision 10) ================'
\echo '---- 5a as today: no index on venues(city)'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, name FROM venues WHERE city = 'Pune';
\echo '---- 5b WITH a trial index (created and rolled back)'
BEGIN;
CREATE INDEX ix_venues_city_trial ON venues (city);
ANALYZE venues;
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, name FROM venues WHERE city = 'Pune';
ROLLBACK;
