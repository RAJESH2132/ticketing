-- P1-T5 5c seed (ADR-016): 50 venues in 10 cities, 2,000 events, about 5,000 shows with prices.
-- LOCAL MEASUREMENT ONLY (EXPLAIN drill). Never a Flyway migration: it must not reach production.
--
-- Re-runnable: it first deletes its own rows (seed organizer id, "Seed Road" venues).
-- Repeatable:  ids come from md5('seed-…' || n), and setseed() fixes the random() sequence.
-- Gap on purpose: seeded shows have NO seats (seat maps are P1-T6).
--
-- Run from the repo root, with the stack up and the app started once (Flyway made the tables):
--   Get-Content scripts/seed/catalog-seed.sql -Raw |
--     docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'

\set ON_ERROR_STOP on
\set seed_org '5eed5eed-0000-4000-8000-000000000000'

BEGIN;

-- 1. Remove an earlier seed (children first, because of the foreign keys).
DELETE FROM show_pricing
WHERE show_id IN (SELECT s.id FROM shows s JOIN events e ON e.id = s.event_id
                  WHERE e.organizer_id = :'seed_org');
DELETE FROM shows WHERE event_id IN (SELECT id FROM events WHERE organizer_id = :'seed_org');
DELETE FROM events WHERE organizer_id = :'seed_org';
DELETE FROM venues WHERE address LIKE '% Seed Road';

SELECT setseed(0.42); -- same "random" numbers on every run

-- 2. Venues: 5 per city, all in India's time zone.
INSERT INTO venues (id, name, city, address, timezone, created_at, updated_at)
SELECT md5('seed-venue-' || g)::uuid,
       'Seed Venue ' || g,
       (ARRAY['Mumbai', 'Delhi', 'Bengaluru', 'Pune', 'Chennai',
              'Hyderabad', 'Kolkata', 'Ahmedabad', 'Jaipur', 'Goa'])[1 + g % 10],
       g || ' Seed Road',
       'Asia/Kolkata', now(), now()
FROM generate_series(1, 50) AS g;

-- 3. Events: about 85% PUBLISHED, 10% DRAFT, 5% CANCELLED; titles from small word lists, so
--    full-text searches like "jazz" match roughly 1 event in 10.
INSERT INTO events (id, organizer_id, title, description, category, status, version,
                    created_at, updated_at)
SELECT md5('seed-event-' || g)::uuid,
       :'seed_org',
       (ARRAY['Midnight', 'Golden', 'Electric', 'Acoustic', 'Grand',
              'Velvet', 'Summer', 'Monsoon', 'Neon', 'Royal'])[1 + floor(random() * 10)::int]
         || ' ' ||
       (ARRAY['Jazz', 'Rock', 'Comedy', 'Theatre', 'Cricket',
              'Tech', 'Poetry', 'Dance', 'Opera', 'Indie'])[1 + floor(random() * 10)::int]
         || ' ' ||
       (ARRAY['Night', 'Festival', 'Show', 'Gala', 'Live',
              'Summit', 'Evening', 'Tour'])[1 + floor(random() * 8)::int]
         || ' #' || g,
       'Seeded event ' || g || '. ' ||
       (ARRAY['An evening of live music.', 'Stand-up and laughs.', 'A play in three acts.',
              'Match day with friends.', 'Talks and workshops.',
              'Something for everyone.'])[1 + floor(random() * 6)::int],
       (ARRAY['MUSIC', 'COMEDY', 'THEATRE', 'SPORTS', 'CONFERENCE',
              'OTHER'])[1 + floor(random() * 6)::int],
       CASE WHEN r < 0.85 THEN 'PUBLISHED' WHEN r < 0.95 THEN 'DRAFT' ELSE 'CANCELLED' END,
       0, now(), now()
FROM (SELECT g, random() AS r FROM generate_series(1, 2000) AS g) AS x;

-- 4. Shows: each on a random event and venue; start between 20 days ago and 180 days ahead,
--    at 18:00-21:00 UTC. Past shows are COMPLETED, 5% CANCELLED, the rest ON_SALE or SCHEDULED.
INSERT INTO shows (id, event_id, venue_id, starts_at, ends_at, sales_open_at, status, version,
                   created_at, updated_at)
SELECT md5('seed-show-' || g)::uuid,
       md5('seed-event-' || (1 + floor(random() * 2000)::int))::uuid,
       md5('seed-venue-' || (1 + floor(random() * 50)::int))::uuid,
       starts_at,
       starts_at + interval '3 hours',
       starts_at - interval '30 days',
       CASE WHEN r < 0.05 THEN 'CANCELLED'
            WHEN starts_at < now() THEN 'COMPLETED'
            WHEN r < 0.50 THEN 'ON_SALE'
            ELSE 'SCHEDULED' END,
       0, now(), now()
FROM (SELECT g,
             random() AS r,
             date_trunc('day', now())
               + (floor(random() * 200)::int - 20) * interval '1 day'
               + (18 + floor(random() * 4)::int) * interval '1 hour' AS starts_at
      FROM generate_series(1, 5000) AS g) AS x;

-- 5. Prices: STANDARD and PREMIUM for every show, VIP for about half.
--    The coin flip (has_vip) is made per SHOW inside the subquery. Written as
--    "WHERE tier <> 'VIP' OR random() < 0.5" the planner pushes the condition down to the 3-row
--    VALUES list and flips once per TIER: then either every show or no show gets a VIP price.
INSERT INTO show_pricing (show_id, price_tier, price_minor, currency)
SELECT s.id, t.tier, t.base * (1 + floor(random() * 4)::int), 'INR'
FROM (SELECT s.id, random() < 0.5 AS has_vip
      FROM shows s JOIN events e ON e.id = s.event_id
      WHERE e.organizer_id = :'seed_org') AS s
CROSS JOIN (VALUES ('STANDARD', 50000), ('PREMIUM', 150000), ('VIP', 400000)) AS t(tier, base)
WHERE t.tier <> 'VIP' OR s.has_vip;

COMMIT;

-- 6. VACUUM ANALYZE, not just ANALYZE (notes Q12.2):
--    ANALYZE   = fresh statistics, so the planner knows the new row counts (notes Q9.3);
--    VACUUM    = also merges the GIN index's "pending list". Right after a bulk insert all new
--                search_vector entries sit in that unsorted list, the planner prices the GIN index
--                as expensive and full-text search falls back to a Seq Scan until autovacuum runs.
--    (VACUUM cannot run inside BEGIN/COMMIT, so it comes after the COMMIT above.)
VACUUM ANALYZE venues;
VACUUM ANALYZE events;
VACUUM ANALYZE shows;
VACUUM ANALYZE show_pricing;

-- 7. What we made.
SELECT 'venues' AS seeded, count(*) FROM venues WHERE address LIKE '% Seed Road'
UNION ALL SELECT 'events', count(*) FROM events WHERE organizer_id = :'seed_org'
UNION ALL SELECT 'events PUBLISHED', count(*) FROM events
          WHERE organizer_id = :'seed_org' AND status = 'PUBLISHED'
UNION ALL SELECT 'shows', count(*) FROM shows s JOIN events e ON e.id = s.event_id
          WHERE e.organizer_id = :'seed_org'
UNION ALL SELECT 'shows upcoming', count(*) FROM shows s JOIN events e ON e.id = s.event_id
          WHERE e.organizer_id = :'seed_org' AND s.starts_at >= now()
UNION ALL SELECT 'prices', count(*) FROM show_pricing p JOIN shows s ON s.id = p.show_id
          JOIN events e ON e.id = s.event_id WHERE e.organizer_id = :'seed_org';
