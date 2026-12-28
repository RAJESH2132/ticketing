-- V10: full-text search on events (SPEC 5.1, 5.2; ADR-013).
-- A GENERATED column: Postgres recomputes it on every INSERT and UPDATE; Java never writes it.
-- Title words weigh more (A) than description words (B) when results are ranked.
ALTER TABLE events
    ADD COLUMN search_vector tsvector
    GENERATED ALWAYS AS (
        setweight(to_tsvector('english', title), 'A') ||
        setweight(to_tsvector('english', description), 'B')
    ) STORED;

-- GIN = inverted index (word → rows): makes "search_vector @@ query" fast.
CREATE INDEX ix_events_search_vector ON events USING gin (search_vector);

-- The public list filters by status (PUBLISHED) and often by category (SPEC 5.2).
CREATE INDEX ix_events_status_category ON events (status, category);
