-- P1-T6 EXPLAIN drill (ADR-017 6): the seat-map query WITH and WITHOUT the covering index.
-- Run AFTER catalog-seed.sql, from the repo root (the app must have started once, so V11 ran):
--   Get-Content scripts/seed/explain-seat-map.sql -Raw |
--     docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > $env:TEMP\explain-seats.txt
--
-- Step 0 gives 40 seeded shows 5,000 seats each (Gold 10x20, Silver 40x50, General 70x40) =
-- 200,000 seats, so the table is big enough for the planner to make real choices. Re-runnable:
-- it deletes its own seats first. Only seed shows are touched (organizer 5eed5eed-...).
--
-- What to read: the scan node (Index Only Scan / Index Scan / Bitmap Heap Scan), "Heap Fetches"
-- (how often an Index Only Scan still had to visit the table), "Buffers: shared hit=" (8 KB pages),
-- a "Sort" node (length(row_label) cannot come from the index order), "Execution Time".

\set ON_ERROR_STOP on
\pset pager off

-- ---------- 0. seats for 40 seeded shows ----------
CREATE TEMP TABLE seat_shows AS
SELECT s.id AS show_id
FROM shows s JOIN events e ON e.id = s.event_id
WHERE e.organizer_id = '5eed5eed-0000-4000-8000-000000000000'
ORDER BY s.id
LIMIT 40;

DELETE FROM show_seats WHERE show_id IN (SELECT show_id FROM seat_shows);
DELETE FROM show_seat_maps WHERE show_id IN (SELECT show_id FROM seat_shows);

-- rows 0..25 → A..Z, 26.. → AA, AB ... (same labels as RowLabels.java, up to ZZ)
INSERT INTO show_seats (id, show_id, section_name, row_label, seat_number, price_minor, status,
                        version)
SELECT md5('seat|' || ss.show_id || '|' || b.name || '|' || r || '|' || n)::uuid,
       ss.show_id,
       b.name,
       CASE WHEN r < 26 THEN chr(65 + r) ELSE chr(64 + r / 26) || chr(65 + r % 26) END,
       n,
       b.price,
       'AVAILABLE',
       0
FROM seat_shows ss
CROSS JOIN (VALUES ('Gold', 10, 20, 900000), ('Silver', 40, 50, 300000),
                   ('General', 70, 40, 150000)) AS b(name, row_count, per_row, price)
CROSS JOIN LATERAL generate_series(0, b.row_count - 1) AS r
CROSS JOIN LATERAL generate_series(1, b.per_row) AS n;

INSERT INTO show_seat_maps (show_id, version, created_at, updated_at)
SELECT show_id, 0, now(), now() FROM seat_shows;

-- Fresh statistics AND the visibility map (needed for Heap Fetches: 0), like the catalog seed.
VACUUM ANALYZE show_seats;
VACUUM ANALYZE show_seat_maps;

SELECT show_id AS map_show FROM seat_shows ORDER BY show_id LIMIT 1
\gset
\echo map_show = :map_show

SELECT count(*) AS seats_in_table, pg_relation_size('show_seats') / 8192 AS table_pages,
       pg_relation_size('ix_show_seats_map') / 8192 AS covering_index_pages,
       pg_relation_size('uq_show_seats_seat') / 8192 AS unique_index_pages
FROM show_seats;

-- The query Hibernate sends for JpaSeatMapReader.read (same columns, filter and order).
\echo
\echo '================ A. WITH the covering index ix_show_seats_map ================'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, section_name, row_label, seat_number, status, price_minor
FROM show_seats
WHERE show_id = :'map_show'
ORDER BY section_name, length(row_label), row_label, seat_number;

\echo
\echo '================ B. WITHOUT it (only the UNIQUE index is left) ================'
BEGIN;
DROP INDEX ix_show_seats_map;
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, section_name, row_label, seat_number, status, price_minor
FROM show_seats
WHERE show_id = :'map_show'
ORDER BY section_name, length(row_label), row_label, seat_number;
ROLLBACK;

\echo
\echo '================ C. Heap Fetches: change 1,200 seats, then VACUUM ================'
-- row_label < 'K' is a TEXT comparison: A..J (10 rows) but also AA..AN (14 rows), because 'AA' < 'K'
-- as text: 24 rows x 50 = 1,200 seats. The same sort trap the seat map avoids with length().
-- Changed rows live on pages that are no longer "all-visible": the Index Only Scan must visit the
-- table for them to check visibility. VACUUM marks the pages all-visible again.
UPDATE show_seats SET status = 'BOOKED', version = version + 1
WHERE show_id = :'map_show' AND section_name = 'Silver' AND row_label < 'K';
\echo '---- C1 right after the update (expect Heap Fetches > 0)'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, section_name, row_label, seat_number, status, price_minor
FROM show_seats
WHERE show_id = :'map_show'
ORDER BY section_name, length(row_label), row_label, seat_number;
VACUUM show_seats;
\echo '---- C2 after VACUUM (expect Heap Fetches: 0)'
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, section_name, row_label, seat_number, status, price_minor
FROM show_seats
WHERE show_id = :'map_show'
ORDER BY section_name, length(row_label), row_label, seat_number;

-- put the drill seats back to AVAILABLE
UPDATE show_seats SET status = 'AVAILABLE', version = version + 1
WHERE show_id = :'map_show' AND status = 'BOOKED';

\echo
\echo '================ D. The 304 path: the version lookup ================'
EXPLAIN (ANALYZE, BUFFERS)
SELECT version FROM show_seat_maps WHERE show_id = :'map_show';
