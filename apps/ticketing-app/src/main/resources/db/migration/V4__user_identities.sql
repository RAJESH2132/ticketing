-- V4: social login identities (identity module). SPEC section 5, ADR-007.

-- 1. users.email may now be NULL: social-only accounts whose provider sent no email, or an
--    unverified one, get no email on the account (it is kept on the identity row instead).
--    UNIQUE (uq_users_email) still holds: Postgres never treats two NULLs as equal.
ALTER TABLE users ALTER COLUMN email DROP NOT NULL;

-- 2. One row per way a person signs in with a provider. One user can have several.
CREATE TABLE user_identities (
    id                uuid         PRIMARY KEY,
    user_id           uuid         NOT NULL REFERENCES users(id),  -- the person this login belongs to
    provider          varchar(20)  NOT NULL,                       -- GOOGLE, MICROSOFT (LOCAL reserved)
    provider_subject  varchar(255) NOT NULL,                       -- the provider's `sub`
    email             citext,                                      -- as the provider sent it; may be NULL
    email_verified    boolean      NOT NULL,                       -- false when unverified or missing
    created_at        timestamptz  NOT NULL,
    CONSTRAINT uq_user_identities_provider_subject UNIQUE (provider, provider_subject)  -- the identity key
);

-- Foreign keys are not indexed automatically in Postgres (notes p1-t1 Q18):
-- needed for "all identities of user X" and for deleting a user.
CREATE INDEX ix_user_identities_user_id ON user_identities (user_id);
