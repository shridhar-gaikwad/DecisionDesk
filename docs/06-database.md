# 06 — Database

Source: plan §10, §3 (D3, D4, D11). Labels: see [01-requirements](01-requirements.md#labels). Decision records: [ADR-0002 pgvector](adr/0002-pgvector.md), [ADR-0003 tenancy](adr/0003-tenancy-shared-tables.md).

**As built:** one schema, not one per service — the single-module collapse ([ADR-0007](adr/0007-single-module-app.md))
amended [ADR-0002](adr/0002-pgvector.md)'s "one schema per service" decision. Six tables, not seven: no
`decision_trace` table exists (see below).

## Layout

- One **PostgreSQL 17 + pgvector** instance (`pgvector/pgvector:pg17`) [C].
- **One schema** (`decisiondesk`, `spring.flyway.schemas`) and **one DB role** — everything runs in one process,
  so there's no per-service ownership boundary left to enforce with separate schemas/roles.
- Shared tables; every tenant-owned table has `organization_id` [C].
- `app_user`, `assistant` and `question_log` reference `organization.id` with a real FK (`ON DELETE CASCADE`).
  `document` and `document_chunk` keep `organization_id` as a plain `NOT NULL` column with **no FK** — kept
  "logical" on purpose (a leftover from the per-service-schema plan where it genuinely couldn't be a FK), so
  tenant isolation there is enforced only by always filtering on it in code, never by the database.
- Flyway, one migration history, `src/main/resources/db/migration`, `V1`–`V4` [E §15].
- Six tables cover the MVP: `organization`, `app_user`, `document`, `document_chunk`, `assistant`, `question_log`.
  Deferred: `organization_user` (one org per user), `knowledge_base` (1:1 with org), a persisted decision trace
  (see below) [I].

## Entities

| Table | Purpose | Key columns | Constraints |
|---|---|---|---|
| `organization` | The tenant | `id uuid`, `name`, `slug`, `created_at` | `slug` unique |
| `app_user` | Admin login (`user` is an SQL keyword) | `id`, `organization_id`, `email`, `password_hash` (BCrypt), `role` (`ADMIN`), `created_at` | FK → `organization`; `email` unique |
| `document` | Uploaded PDF metadata | `id`, `organization_id`, `original_filename`, `storage_path`, `size_bytes`, `page_count`, `sha256`, `status`, `error_code`, `chunk_count`, `uploaded_by`, `created_at`, `processed_at` | unique `(organization_id, sha256)`; checks below; `organization_id` not a FK |
| `document_chunk` | Retrievable unit | `id`, `organization_id`, `document_id`, `page_number`, `chunk_index`, `content`, `content_tsv` (generated), `embedding vector(768)`, `embedding_model`, `token_count` | FK → `document` `ON DELETE CASCADE`; unique `(document_id, chunk_index)`; `organization_id` not a FK |
| `assistant` | Public assistant, one per org | `id`, `organization_id`, `display_name`, `welcome_message`, `token_hash`, `token_ciphertext`, `token_prefix`, `status`, `demo_mode`, `token_rotated_at` | FK → `organization`; `organization_id` unique; `token_hash` unique |
| `question_log` | One row per visitor question; usage stats | `id`, `organization_id`, `assistant_id`, `session_id`, `question_text` (truncated), `question_type`, `outcome`, `citations jsonb`, `best_similarity`, `latency_ms`, `created_at` | FK → `organization`, FK → `assistant` |

Notes:

- `question_log.citations` replaces the plan's `references`, because `REFERENCES` is a reserved word in PostgreSQL [I].
- `question_log.best_similarity` was added to measure and calibrate the retrieval similarity floor (see
  [docs/STATUS-AND-RUNBOOK.md §1.9](STATUS-AND-RUNBOOK.md)) — not in the original plan.
- `assistant.token_ciphertext` (AES-GCM, key from env) lets the dashboard show the URL at any time; `token_hash` (SHA-256) is used for lookup. This is the plan's recommended "hash + encrypted" option [R].
- `assistant.demo_mode` gates the decision trace in `/api/ask` responses [R].

**No `decision_trace` table.** The plan called for persisting one row per decision for explainability. As built,
`DecisionTrace` is a Java record built fresh on every request and returned in the API response only when
`includeTrace=true` **and** the assistant's `demo_mode` is on (see [05-ai-decision-pipeline](05-ai-decision-pipeline.md#decision-trace-demo-mode)) —
it is never written to the database. A past trace can't be looked up later; only the live request/response
carries one.

Enumerations (stored as `text` with `CHECK`):

| Column | Values |
|---|---|
| `app_user.role` | `ADMIN` |
| `document.status` | `PROCESSING`, `READY`, `FAILED` |
| `assistant.status` | `ACTIVE`, `DISABLED` |
| `question_log.outcome` | `ANSWERED`, `UNANSWERED`, `NEEDS_REVIEW`, `ERROR` |

## ER diagram

```mermaid
erDiagram
  ORGANIZATION ||--o{ APP_USER : has
  ORGANIZATION ||--o{ DOCUMENT : owns
  DOCUMENT ||--o{ DOCUMENT_CHUNK : "split into"
  ORGANIZATION ||--|| ASSISTANT : has
  ASSISTANT ||--o{ QUESTION_LOG : receives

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
    uuid organization_id "not a FK, by design"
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
    uuid organization_id "not a FK, by design"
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
    uuid organization_id FK, UK
    string display_name
    string welcome_message
    string token_hash UK
    bytea token_ciphertext
    string token_prefix
    string status
  }
  QUESTION_LOG {
    uuid id PK
    uuid organization_id FK
    uuid assistant_id FK
    string question_type
    string outcome
    jsonb citations
    double best_similarity
    int latency_ms
    timestamptz created_at
  }
```

Source: [diagrams/er-diagram.mmd](diagrams/er-diagram.mmd)

## Key DDL (as built, abridged)

```sql
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;

CREATE TABLE document (
  id                 uuid        PRIMARY KEY,
  organization_id    uuid        NOT NULL,
  original_filename  text        NOT NULL,
  storage_path       text        NOT NULL,
  size_bytes         bigint      NOT NULL CHECK (size_bytes BETWEEN 1 AND 10485760),
  page_count         int         NOT NULL CHECK (page_count BETWEEN 1 AND 20),
  sha256             varchar(64) NOT NULL,
  status             text        NOT NULL CHECK (status IN ('PROCESSING', 'READY', 'FAILED')),
  error_code         text,
  chunk_count        int         NOT NULL DEFAULT 0,
  uploaded_by        uuid        NOT NULL,
  created_at         timestamptz NOT NULL DEFAULT now(),
  processed_at       timestamptz,
  CONSTRAINT document_org_sha256_key UNIQUE (organization_id, sha256)
);

CREATE TABLE document_chunk (
  id               uuid        PRIMARY KEY,
  organization_id  uuid        NOT NULL,
  document_id      uuid        NOT NULL REFERENCES document (id) ON DELETE CASCADE,
  page_number      int         NOT NULL CHECK (page_number BETWEEN 1 AND 20),
  chunk_index      int         NOT NULL,
  content          text        NOT NULL,
  content_tsv      tsvector    GENERATED ALWAYS AS (to_tsvector('english', content)) STORED,
  embedding        vector(768) NOT NULL,
  embedding_model  text        NOT NULL,
  token_count      int         NOT NULL,
  CONSTRAINT document_chunk_order_key UNIQUE (document_id, chunk_index)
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

## Vector search and the tenant filter

With HNSW, the `WHERE organization_id = ?` filter is applied **after** the index scan, so a selective tenant filter can return fewer than k rows [I]. Mitigations [R]:

- `SET hnsw.ef_search = 100` (default 40) for retrieval queries;
- pgvector 0.8+: `SET hnsw.iterative_scan = relaxed_order` so the scan continues until enough rows pass the filter;
- at MVP scale (≤ 10 docs × 20 pages per org, a few hundred chunks) an exact scan is fast anyway, so correctness never depends on the index.

## What is stored where

| Data | Store | Why |
|---|---|---|
| Orgs, users, document metadata, assistant config, question log | PostgreSQL, schema `decisiondesk` | Transactions, constraints, joins |
| Chunk text, embeddings, full-text vectors | PostgreSQL + pgvector, same schema | Tenant filter and similarity in one query |
| Original PDF bytes | Volume `pdf-files`: `${PDF_STORAGE_DIR}/{orgId}/{docId}.pdf` (S3/MinIO later) | Large binaries; never on a public path |
| JWT secret, assistant-token encryption key, DB password | Environment (`.env`, not committed) | No secrets in git [E §15] |
| Ollama models | Volume `decisiondesk-ollama-models` | Downloaded once |
| Laya model weights | Volume `decisiondesk-laya-models` | Third-party runtime |

## Bootstrap

`docker-compose.yml`'s `postgres` service creates the database and user from `POSTGRES_USER` /
`POSTGRES_PASSWORD` / `POSTGRES_DB` (the official image's own entrypoint behaviour); Spring Boot's
`spring.flyway.create-schemas: true` then creates the `decisiondesk` schema and runs `V1`–`V4` into it on
startup. There is no custom `init.sh` and no per-service role creation — that was part of the multi-schema plan
this app no longer uses.
