-- Assistant: one public assistant per organization, reached by visitors through a token URL.
-- The token itself is never stored in plain text: token_hash (SHA-256 hex) is used for lookup,
-- token_ciphertext (AES-GCM) lets the dashboard show the URL again (docs/06-database.md).

CREATE TABLE assistant (
    id                uuid        PRIMARY KEY,
    organization_id   uuid        NOT NULL REFERENCES organization (id) ON DELETE CASCADE,
    display_name      text        NOT NULL,
    welcome_message   text        NOT NULL,
    token_hash        varchar(64) NOT NULL,
    token_ciphertext  text        NOT NULL,
    token_prefix      varchar(8)  NOT NULL,
    status            text        NOT NULL DEFAULT 'ACTIVE',
    demo_mode         boolean     NOT NULL DEFAULT false,
    token_rotated_at  timestamptz NOT NULL DEFAULT now(),
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT assistant_organization_key UNIQUE (organization_id),
    CONSTRAINT assistant_token_hash_key UNIQUE (token_hash),
    CONSTRAINT assistant_display_name_length CHECK (char_length(display_name) BETWEEN 1 AND 80),
    CONSTRAINT assistant_welcome_message_length CHECK (char_length(welcome_message) BETWEEN 1 AND 500),
    CONSTRAINT assistant_status_check CHECK (status IN ('ACTIVE', 'DISABLED'))
);
