-- V11: seat-map version per show + covering index for the seat map (P1-T6, ADR-017).
-- Owned by the booking module, like show_seats. One row per show; version goes up by 1 in the
-- same transaction as ANY change to that show's seats, so it can serve as the seat map's ETag.
CREATE TABLE show_seat_maps (
    show_id    uuid        PRIMARY KEY,               -- no FK to shows: other module (SPEC 0.6)
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT ck_show_seat_maps_version CHECK (version >= 0)
);

-- Back-fill: every show that already has seats gets its row, starting at 0.
INSERT INTO show_seat_maps (show_id, version, created_at, updated_at)
SELECT DISTINCT show_id, 0, now(), now()
FROM show_seats;

-- Covering index: the key columns give the order, INCLUDE carries the rest, so the seat-map
-- query can be answered from the index alone (Index Only Scan). Evidence: seat-map-query card.
CREATE INDEX ix_show_seats_map
    ON show_seats (show_id, section_name, row_label, seat_number)
    INCLUDE (id, status, price_minor);
