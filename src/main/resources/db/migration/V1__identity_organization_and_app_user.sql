-- Identity: organizations (the tenants) and their users.
-- Names are unqualified on purpose: Flyway runs this in the service's own schema (spring.flyway.schemas).

CREATE TABLE organization (
    id          uuid        PRIMARY KEY,
    name        text        NOT NULL,
    slug        text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT organization_name_length CHECK (char_length(name) BETWEEN 1 AND 120),
    CONSTRAINT organization_slug_key UNIQUE (slug)
);

-- "user" is an SQL keyword, hence app_user. One organization per user in the MVP.
CREATE TABLE app_user (
    id               uuid        PRIMARY KEY,
    organization_id  uuid        NOT NULL REFERENCES organization (id) ON DELETE CASCADE,
    email            text        NOT NULL,
    password_hash    text        NOT NULL,
    role             text        NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT app_user_email_key UNIQUE (email),
    CONSTRAINT app_user_email_lower_case CHECK (email = lower(email)),
    CONSTRAINT app_user_role_check CHECK (role IN ('ADMIN'))
);

CREATE INDEX app_user_organization_id_idx ON app_user (organization_id);
