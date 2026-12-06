# ADR-0002: PostgreSQL + pgvector as the only datastore

- **Status:** Accepted
- **Date:** 2026-12-03
- **Label:** [C] Constraint (PostgreSQL + pgvector); query approach [R]
- **Plan reference:** §3 D3, D11, D12; §10

## Context

The system needs relational data (orgs, users, document metadata, logs) and vector search over document chunks. Every vector query must be filtered by tenant [E §1, §11]. Each microservice should own its data.

## Decision

- One **PostgreSQL 17 + pgvector** instance (`pgvector/pgvector:pg17`), **one schema and one DB role per service**.
- Embeddings in `knowledge.document_chunk.embedding vector(768)` (`nomic-embed-text`), with an **HNSW** index (`vector_cosine_ops`).
- Full-text column `content_tsv` (generated `tsvector`, GIN index) for an optional hybrid search fused with Reciprocal Rank Fusion.
- Retrieval with **explicit SQL via `JdbcClient`**, not Spring AI's `PgVectorStore`, so `WHERE organization_id = :orgId` is a fixed, reviewable part of every query.

## Alternatives considered

| Option | Why not |
|---|---|
| Separate vector DB (Qdrant, Pinecone, Weaviate) | Extra container or SaaS; tenant filter and metadata live apart from relational data |
| Spring AI `PgVectorStore` | Filters on JSON metadata; the tenant filter is less visible and harder to prove |
| Database per service instance | More containers and memory for no MVP benefit; schemas give the same ownership boundary |
| MySQL / MongoDB | No equivalent of pgvector + full-text in one engine |

## Consequences

- **Positive:** tenant filter and similarity in one SQL statement; transactions across metadata and chunks; one backup; Testcontainers uses the same image.
- **Negative:** one instance is a shared failure point (acceptable for an MVP, documented); HNSW applies the tenant filter after the index scan and can return fewer than k rows.
- **Mitigations:** `hnsw.ef_search = 100`, `hnsw.iterative_scan` on pgvector 0.8+; at MVP scale an exact scan is fast anyway.
- **Follow-ups:** changing the embedding model changes the dimension and requires re-embedding; `embedding_model` is stored per chunk to detect this.

## Amendment (2026-12-06)

[ADR-0007](0007-single-module-app.md) collapsed the services into one Spring Boot module, so "one schema and one
DB role per service" no longer applies: the build uses **one schema** (`decisiondesk`) and **one DB role**, with
one Flyway migration history. Everything else here (pgvector, HNSW, explicit `JdbcClient` SQL, the tenant filter
in every query) is unchanged and still accurately describes the build.
