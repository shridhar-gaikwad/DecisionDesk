-- Knowledge base: uploaded PDFs and their retrievable chunks (docs/06-database.md).
-- pgvector normally comes from the database bootstrap script; IF NOT EXISTS makes this a no-op then.
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;

CREATE TABLE document (
    id                 uuid        PRIMARY KEY,
    organization_id    uuid        NOT NULL,
    original_filename  text        NOT NULL,
    storage_path       text        NOT NULL,
    size_bytes         bigint      NOT NULL,
    page_count         int         NOT NULL,
    sha256             varchar(64) NOT NULL,
    status             text        NOT NULL,
    error_code         text,
    chunk_count        int         NOT NULL DEFAULT 0,
    uploaded_by        uuid        NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    processed_at       timestamptz,
    CONSTRAINT document_size_check   CHECK (size_bytes BETWEEN 1 AND 10485760),
    CONSTRAINT document_pages_check  CHECK (page_count BETWEEN 1 AND 20),
    CONSTRAINT document_status_check CHECK (status IN ('PROCESSING', 'READY', 'FAILED')),
    CONSTRAINT document_org_sha256_key UNIQUE (organization_id, sha256)
);

CREATE INDEX document_org_status_idx ON document (organization_id, status);

-- One row per chunk. A chunk never spans two pages, so every answer can cite "File.pdf, page N".
-- Vector (semantic) and full-text (keyword) search both run on this table, always filtered by organization_id.
CREATE TABLE document_chunk (
    id               uuid        PRIMARY KEY,
    organization_id  uuid        NOT NULL,
    document_id      uuid        NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    page_number      int         NOT NULL,
    chunk_index      int         NOT NULL,
    content          text        NOT NULL,
    content_tsv      tsvector    GENERATED ALWAYS AS (to_tsvector('english', content)) STORED,
    embedding        vector(768) NOT NULL,
    embedding_model  text        NOT NULL,
    token_count      int         NOT NULL,
    CONSTRAINT document_chunk_page_check CHECK (page_number BETWEEN 1 AND 20),
    CONSTRAINT document_chunk_order_key UNIQUE (document_id, chunk_index)
);

CREATE INDEX document_chunk_embedding_idx ON document_chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX document_chunk_tsv_idx ON document_chunk USING gin (content_tsv);
CREATE INDEX document_chunk_org_doc_idx ON document_chunk (organization_id, document_id);
