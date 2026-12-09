-- V3: refresh tokens (identity module). SPEC section 5, ADR-005.
CREATE TABLE refresh_tokens (
    id           uuid         PRIMARY KEY,
    user_id      uuid         NOT NULL REFERENCES users(id),  
    family_id    uuid         NOT NULL,                       -- all tokens from one login
    token_hash   varchar(64)  NOT NULL,                       -- SHA-256 as 64 hex characters
    expires_at   timestamptz  NOT NULL,
    revoked_at   timestamptz,                                 -- NULL = not revoked
    replaced_by  uuid,                                        -- NULL = not used yet
    ip           varchar(45),                                 -- 45 = longest IPv6 text
    user_agent   varchar(255),
    created_at   timestamptz  NOT NULL,
    CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash)     -- one row per token; fast lookup
);

CREATE INDEX ix_refresh_tokens_family_id ON refresh_tokens (family_id); 
