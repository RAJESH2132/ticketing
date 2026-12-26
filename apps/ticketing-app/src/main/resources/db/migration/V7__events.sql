-- V7: events (catalog module). SPEC 5.1, P1-T4 4b.
CREATE TABLE events (
    id            uuid         PRIMARY KEY,   -- made by the application
    organizer_id  uuid         NOT NULL,      -- a user id. No FK: users belong to the identity
                                              -- module; modules link by id only (SPEC 0.6)
    title         varchar(200) NOT NULL,
    description   text         NOT NULL,      -- length limited by validation (5000)
    category      varchar(20)  NOT NULL,
    status        varchar(20)  NOT NULL,
    version       bigint       NOT NULL,      -- optimistic lock (JPA @Version), sent as the ETag
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    CONSTRAINT ck_events_status   CHECK (status IN ('DRAFT', 'PUBLISHED', 'CANCELLED')),
    CONSTRAINT ck_events_category CHECK (category IN
        ('MUSIC', 'COMEDY', 'THEATRE', 'SPORTS', 'CONFERENCE', 'OTHER'))
);
-- search_vector (tsvector) and the list indexes come in P1-T5, with full-text search.
-- No index on organizer_id yet: every lookup in 4b is by primary key (id).
