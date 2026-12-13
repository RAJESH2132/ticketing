-- V5: user roles (identity module). SPEC section 5, P1-T3.
CREATE TABLE user_roles(
    user_id uuid NOT NULL REFERENCES users(id),
    role varchar(20) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),  -- when the role was granted (audit)
    CONSTRAINT pk_user_role PRIMARY KEY(user_id, role),
    CONSTRAINT ck_user_roles_role CHECK (role IN ('USER', 'ORGANIZER', 'ADMIN'))
);

-- Users created before V5 have no roles yet: give each of them USER.
INSERT INTO user_roles(user_id, role)
SELECT id, 'USER' FROM users;
