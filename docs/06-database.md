# 06 — Database

Source: plan §10, §3 (D3, D4, D11). Labels: see [01-requirements](01-requirements.md#labels). Decision records: [ADR-0002 pgvector](adr/0002-pgvector.md), [ADR-0003 tenancy](adr/0003-tenancy-shared-tables.md).

## Layout

- One **PostgreSQL 17 + pgvector** instance (`pgvector/pgvector:pg17`) [C].
- **One schema and one DB role per service** [C]: `identity`, `knowledge`, `assistant`. `decision-service` is stateless and has none.
- Shared tables inside each schema; every tenant-owned table has `organization_id` [C].
- Links that cross schemas (`document.organization_id`, `assistant.organization_id`) are **logical**, not FKs.
- Flyway per service, `spring.flyway.schemas=<schema>`, migrations in `src/main/resources/db/migration` [E §15] + [R].
- Seven tables cover the MVP. Deferred: `organization_user` (one org per user), `knowledge_base` (1:1 with org), `chat_session` (`session_id` column only), persisted decision models [I].

## Entities

| Table (schema) | Purpose | Key columns | Constraints |
|---|---|---|---|
| `organization` (identity) | The tenant | `id uuid`, `name`, `slug`, `created_at` | `slug` unique |
| `app_user` (identity) | Admin login (`user` is an SQL keyword) | `id`, `organization_id`, `email` (lower-case), `password_hash` (BCrypt), `role` (`ADMIN`), `created_at` | FK → `organization`; `email` unique |
| `document` (knowledge) | Uploaded PDF metadata | `id`, `organization_id`, `original_filename`, `storage_path`, `size_bytes`, `page_count`, `sha256`, `status`, `error_code`, `chunk_count`, `uploaded_by`, `created_at`, `processed_at` | unique `(organization_id, sha256)`; checks below |
| `document_chunk` (knowledge) | Retrievable unit | `id`, `organization_id` (denormalised), `document_id`, `page_number`, `chunk_index`, `content`, `content_tsv` (generated), `embedding vector(768)`, `embedding_model`, `token_count` | FK → `document` `ON DELETE CASCADE` |
| `assistant` (assistant) | Public assistant, one per org | `id`, `organization_id`, `display_name`, `welcome_message`, `token_hash`, `token_ciphertext`, `token_prefix`, `status`, `demo_mode`, `token_rotated_at` | `organization_id` unique; `token_hash` unique |
| `question_log` (assistant) | One row per visitor question; usage stats | `id`, `organization_id`, `assistant_id`, `session_id`, `question_text` (truncated), `question_type`, `outcome`, `citations jsonb`, `latency_ms`, `created_at` | FK → `assistant` |
| `decision_trace` (assistant) | One row per decision, for explainability | `id`, `question_log_id`, `organization_id`, `decision_key`, `decision_type`, `adapter`, `input_summary jsonb`, `result jsonb`, `confidence`, `status`, `latency_ms` | FK → `question_log` `ON DELETE CASCADE` |

Notes:

- `question_log.citations` replaces the plan's `references`, because `REFERENCES` is a reserved word in PostgreSQL [I].
- `assistant.token_ciphertext` (AES-GCM, key from env) lets the dashboard show the URL at any time; `token_hash` (SHA-256) is used for lookup. This is the plan's recommended "hash + encrypted" option [R].
- `assistant.demo_mode` gates the decision trace in `/api/ask` responses [R].

Enumerations (stored as `text` with `CHECK`):

| Column | Values |
|---|---|
| `app_user.role` | `ADMIN` |
| `document.status` | `PROCESSING`, `READY`, `FAILED` |
| `assistant.status` | `ACTIVE`, `DISABLED` |
| `question_log.outcome` | `ANSWERED`, `UNANSWERED`, `NEEDS_REVIEW`, `ERROR` |
| `decision_trace.status` | `DECIDED`, `UNCERTAIN`, `UNKNOWN`, `FAILED` |

## ER diagram

Logical model: links from `DOCUMENT` and `ASSISTANT` to `ORGANIZATION` cross schemas and are not enforced FKs.

```mermaid
erDiagram
  ORGANIZATION ||--o{ APP_USER : has
  ORGANIZATION ||--o{ DOCUMENT : owns
  DOCUMENT ||--o{ DOCUMENT_CHUNK : "split into"
  ORGANIZATION ||--|| ASSISTANT : has
  ASSISTANT ||--o{ QUESTION_LOG : receives
  QUESTION_LOG ||--o{ DECISION_TRACE : records

  ORGANIZATION {
    uuid id PK
    string name
    string slug UK
    timestamptz created_at
  }
  APP_USER {
    uuid id PK
    uuid organization_id FK
    string email UK
    string password_hash
    string role
    timestamptz created_at
  }
  DOCUMENT {
    uuid id PK
    uuid organization_id "logical ref"
    string original_filename
    string storage_path
    bigint size_bytes
    int page_count
    string sha256
    string status
    string error_code
    int chunk_count
    timestamptz created_at
  }
  DOCUMENT_CHUNK {
    uuid id PK
    uuid organization_id "denormalised"
    uuid document_id FK
    int page_number
    int chunk_index
    text content
    tsvector content_tsv
    vector embedding "768 dims"
    string embedding_model
  }
  ASSISTANT {
    uuid id PK
    uuid organization_id UK "logical ref"
    string display_name
    string welcome_message
    string token_hash UK
    bytea token_ciphertext
    string token_prefix
    string status
  }
  QUESTION_LOG {
    uuid id PK
    uuid organization_id
    uuid assistant_id FK
    string question_type
    string outcome
    jsonb citations
    int latency_ms
    timestamptz created_at
  }
  DECISION_TRACE {
    uuid id PK
    uuid question_log_id FK
    uuid organization_id
    string decision_key
    string decision_type
    string adapter
    jsonb result
    double confidence
    string status
  }
```

Source: [diagrams/er-diagram.mmd](diagrams/er-diagram.mmd)

## Key DDL (knowledge schema, sketch)

```sql
CREATE EXTENSION IF NOT EXISTS vector;   -- once, by the bootstrap script

CREATE TABLE knowledge.document (
  id                uuid PRIMARY KEY,
  organization_id   uuid        NOT NULL,
  original_filename text        NOT NULL,
  storage_path      text        NOT NULL,
  size_bytes        bigint      NOT NULL CHECK (size_bytes BETWEEN 1 AND 10485760),
  page_count        int         NOT NULL CHECK (page_count BETWEEN 1 AND 20),
  sha256            char(64)    NOT NULL,
  status            text        NOT NULL CHECK (status IN ('PROCESSING','READY','FAILED')),
  error_code        text,
  chunk_count       int         NOT NULL DEFAULT 0,
  uploaded_by       uuid        NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  processed_at      timestamptz,
  UNIQUE (organization_id, sha256)
);

CREATE TABLE knowledge.document_chunk (
  id              uuid PRIMARY KEY,
  organization_id uuid    NOT NULL,
  document_id     uuid    NOT NULL REFERENCES knowledge.document(id) ON DELETE CASCADE,
  page_number     int     NOT NULL CHECK (page_number BETWEEN 1 AND 20),
  chunk_index     int     NOT NULL,
  content         text    NOT NULL,
  content_tsv     tsvector GENERATED ALWAYS AS (to_tsvector('english', content)) STORED,
  embedding       vector(768) NOT NULL,
  embedding_model text    NOT NULL,
  token_count     int     NOT NULL
);
```

The 10-documents limit is enforced in the service (count + insert under a per-org lock), not by a constraint [I].

## Indexes

| Table | Index | Why |
|---|---|---|
| `document_chunk` | HNSW `(embedding vector_cosine_ops)` | Vector search |
| `document_chunk` | GIN `(content_tsv)` | Full-text branch of hybrid search |
| `document_chunk` | btree `(organization_id, document_id)` | Tenant filter, delete/reprocess |
| `document` | unique `(organization_id, sha256)`; btree `(organization_id, status)` | Per-org dedup; dashboard list |
| `assistant` | unique `(token_hash)`; unique `(organization_id)` | Token lookup on every `/api/ask`; one assistant per org |
| `question_log` | btree `(organization_id, created_at)` | Usage counts |
| `decision_trace` | btree `(question_log_id)` | Trace lookup |

## Vector search and the tenant filter

With HNSW, the `WHERE organization_id = ?` filter is applied **after** the index scan, so a selective tenant filter can return fewer than k rows [I]. Mitigations [R]:

- `SET hnsw.ef_search = 100` (default 40) for retrieval queries;
- pgvector 0.8+: `SET hnsw.iterative_scan = relaxed_order` so the scan continues until enough rows pass the filter;
- at MVP scale (≤ 10 docs × 20 pages per org, a few hundred chunks) an exact scan is fast anyway, so correctness never depends on the index.

## What is stored where

| Data | Store | Why |
|---|---|---|
| Orgs, users, document metadata, assistant config, logs, traces | PostgreSQL | Transactions, constraints, joins |
| Chunk text, embeddings, full-text vectors | PostgreSQL + pgvector (`knowledge` schema) | Tenant filter and similarity in one query |
| Original PDF bytes | Volume `pdf-files`: `/data/files/{orgId}/{docId}.pdf` (S3/MinIO later) | Large binaries; never on a public path |
| JWT secret, internal key, token encryption key, DB passwords | Environment (`.env`, not committed) | No secrets in git [E §15] |
| Ollama models | Volume `ollama-models` | Downloaded once |
| Laya model weights | Volume `laya-models` | Third-party runtime |

## Bootstrap (sketch) [R]

A `docker/postgres/init.sh`, mounted into `/docker-entrypoint-initdb.d/` and run once on the first start, reads the passwords from the container's environment:

```bash
#!/bin/bash
set -e
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
  CREATE EXTENSION IF NOT EXISTS vector;
  CREATE ROLE identity_svc  LOGIN PASSWORD '${IDENTITY_DB_PASSWORD}';
  CREATE ROLE knowledge_svc LOGIN PASSWORD '${KNOWLEDGE_DB_PASSWORD}';
  CREATE ROLE assistant_svc LOGIN PASSWORD '${ASSISTANT_DB_PASSWORD}';
  CREATE SCHEMA identity  AUTHORIZATION identity_svc;
  CREATE SCHEMA knowledge AUTHORIZATION knowledge_svc;
  CREATE SCHEMA assistant AUTHORIZATION assistant_svc;
EOSQL
```

If RLS is enabled (FR-26), the service connects as a separate non-owner role, because table owners bypass RLS.
