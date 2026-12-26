-- V9: one row per physical seat of a show (booking module, SPEC 5.1). Written only through
-- SeatInventory, inside the catalog's transaction (ADR-009).
-- No FK to shows: different module (SPEC 0.6). The single transaction keeps them consistent.
CREATE TABLE show_seats (
    id              uuid         PRIMARY KEY,
    show_id         uuid         NOT NULL,
    section_name    varchar(100) NOT NULL,
    row_label       varchar(10)  NOT NULL,
    seat_number     integer      NOT NULL,
    price_minor     bigint       NOT NULL,                     -- copied from the tier price
    status          varchar(20)  NOT NULL,
    hold_booking_id uuid,                                      -- P1-T7
    hold_expires_at timestamptz,                               -- P1-T7
    version         bigint       NOT NULL,                     -- optimistic lock, P1-T7
    CONSTRAINT uq_show_seats_seat   UNIQUE (show_id, section_name, row_label, seat_number),
    CONSTRAINT ck_show_seats_status CHECK (status IN ('AVAILABLE', 'HELD', 'BOOKED')),
    CONSTRAINT ck_show_seats_number CHECK (seat_number > 0),
    CONSTRAINT ck_show_seats_price  CHECK (price_minor > 0)
);
-- The UNIQUE index starts with show_id, so "all seats of show X" already uses it.
