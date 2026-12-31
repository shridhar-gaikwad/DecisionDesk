-- Ingestion & RAG Service owns this table. document_id is a plain UUID, not a foreign key: Documents
-- Service owns the document table and no cross-service FKs exist (see documents-service's V1__init.sql).
-- A chunk never spans two pages, so every answer can cite "File.pdf, page N". Vector (semantic) and
-- full-text (keyword) search both run on this table, always filtered by organization_id.
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;

CREATE TABLE IF NOT EXISTS document_chunk (
    id               uuid        PRIMARY KEY,
    organization_id  uuid        NOT NULL,
    document_id      uuid        NOT NULL,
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

CREATE INDEX IF NOT EXISTS document_chunk_embedding_idx ON document_chunk USING hnsw (embedding vector_cosine_ops);
CREATE INDEX IF NOT EXISTS document_chunk_tsv_idx ON document_chunk USING gin (content_tsv);
CREATE INDEX IF NOT EXISTS document_chunk_org_doc_idx ON document_chunk (organization_id, document_id);
