-- V8: shows and their prices (catalog module). SPEC 5.1, P1-T4 4c, ADR-012.
CREATE TABLE shows (
    id            uuid        PRIMARY KEY,                     -- made by the application
    event_id      uuid        NOT NULL REFERENCES events(id),  -- same module: real FK
    venue_id      uuid        NOT NULL REFERENCES venues(id),
    starts_at     timestamptz NOT NULL,
    ends_at       timestamptz NOT NULL,
    sales_open_at timestamptz NOT NULL,
    status        varchar(20) NOT NULL,
    version       bigint      NOT NULL,                        -- optimistic lock
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    CONSTRAINT ck_shows_status CHECK (status IN ('SCHEDULED', 'ON_SALE', 'CANCELLED', 'COMPLETED')),
    CONSTRAINT ck_shows_times  CHECK (ends_at > starts_at AND sales_open_at <= starts_at)
);
-- "shows of event X by start time" (SPEC 5.2); starts with event_id, so it also serves the FK.
CREATE INDEX ix_shows_event_starts ON shows (event_id, starts_at);

-- One price per tier per show. No id: a price lives and dies with its show (value object).
CREATE TABLE show_pricing (
    show_id     uuid        NOT NULL REFERENCES shows(id),
    price_tier  varchar(20) NOT NULL,
    price_minor bigint      NOT NULL,                          -- paise, never a float
    currency    varchar(3)  NOT NULL,                          -- ISO 4217, e.g. INR
    PRIMARY KEY (show_id, price_tier),
    CONSTRAINT ck_show_pricing_tier  CHECK (price_tier IN ('STANDARD', 'PREMIUM', 'VIP')),
    CONSTRAINT ck_show_pricing_price CHECK (price_minor > 0)
);
