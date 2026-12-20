-- V6: venues and their sections (catalog module). SPEC 5.1, P1-T4.
CREATE TABLE venues (
    id         uuid         PRIMARY KEY,   -- made by the application
    name       varchar(200) NOT NULL,
    city       varchar(100) NOT NULL,
    address    varchar(300) NOT NULL,
    timezone   varchar(64)    NOT NULL,      -- IANA name, e.g. Asia/Kolkata
    created_at timestamptz  NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE venue_sections (
    id            uuid         PRIMARY KEY,
    venue_id      uuid         NOT NULL REFERENCES venues(id),  -- link to the parent venue (FK)
    name          varchar(100) NOT NULL,
    row_count     integer      NOT NULL,
    seats_per_row integer      NOT NULL,
    price_tier    varchar(20)  NOT NULL,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    CONSTRAINT uq_venue_sections_venue_name UNIQUE (venue_id, name),  -- "Stalls" once per venue
    CONSTRAINT ck_venue_sections_rows       CHECK (row_count > 0),
    CONSTRAINT ck_venue_sections_seats      CHECK (seats_per_row > 0),
    CONSTRAINT ck_venue_sections_tier       CHECK (price_tier IN ('STANDARD', 'PREMIUM', 'VIP'))
);
-- No separate index on venue_sections(venue_id): the UNIQUE (venue_id, name) index starts with
-- venue_id, so "all sections of venue X" (and the FK check on delete) already use it.
