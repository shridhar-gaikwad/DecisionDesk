-- Documents Service owns these tables: organizations, users, document metadata, assistant config.
-- No cross-service foreign keys: Ingestion Service's document_chunk table (its own migration) references
-- document_id only as a plain UUID, validated by calling this service, not by a DB-level FK.

CREATE TABLE organization (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    name       varchar(120) NOT NULL,
    slug       varchar(60)  NOT NULL UNIQUE,
    created_at timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE app_user (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id uuid         NOT NULL REFERENCES organization(id),
    email           varchar(254) NOT NULL UNIQUE,
    password_hash   varchar(100) NOT NULL,
    role            varchar(20)  NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now()
);

CREATE INDEX idx_app_user_organization ON app_user(organization_id);

CREATE TABLE document (
    id                uuid PRIMARY KEY,
    organization_id   uuid         NOT NULL REFERENCES organization(id),
    original_filename varchar(255) NOT NULL,
    storage_path      varchar(300) NOT NULL,
    size_bytes        bigint       NOT NULL,
    page_count        int          NOT NULL,
    sha256            varchar(64)  NOT NULL,
    status            varchar(20)  NOT NULL,
    error_code        varchar(60),
    chunk_count       int          NOT NULL DEFAULT 0,
    uploaded_by       uuid         NOT NULL REFERENCES app_user(id),
    created_at        timestamptz  NOT NULL DEFAULT now(),
    processed_at      timestamptz
);

CREATE INDEX idx_document_organization ON document(organization_id);
CREATE UNIQUE INDEX uq_document_org_sha256 ON document(organization_id, sha256);

CREATE TABLE assistant (
    id                uuid PRIMARY KEY,
    organization_id   uuid         NOT NULL UNIQUE REFERENCES organization(id),
    display_name      varchar(80)  NOT NULL,
    welcome_message   varchar(500) NOT NULL,
    token_hash        varchar(64)  NOT NULL UNIQUE,
    token_ciphertext  varchar(200) NOT NULL,
    token_prefix      varchar(8)   NOT NULL,
    status            varchar(20)  NOT NULL,
    demo_mode         boolean      NOT NULL DEFAULT false,
    token_rotated_at  timestamptz  NOT NULL,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    updated_at        timestamptz  NOT NULL
);
