"""Hybrid search over one organization's chunks, ported from ChunkSearchRepository.java: a vector
branch (cosine distance, HNSW) and a full-text branch (websearch_to_tsquery, GIN), fused with
Reciprocal Rank Fusion. Every branch carries the tenant filter as a fixed clause.

No join on document.status = 'READY' here (unlike the monolith): this service doesn't own the
document table and has no cross-service FK to it. In practice that join was a no-op for surviving
rows anyway — Ingestion only ever writes a document's chunks right before reporting it READY, and
deletes them again before marking it FAILED — except for one gap: Documents Service's delete
endpoint removes the document row but does not yet tell Ingestion to drop its chunks, so a deleted
document's chunks remain searchable as orphans until that's wired up.

Citations resolve a chunk's document_id to a filename by calling Documents Service separately
(e.g. GET /api/documents) rather than joining here, for the same data-ownership reason."""

from dataclasses import dataclass
from uuid import UUID

import asyncpg

_SQL = """
    WITH vec AS (
        SELECT c.id,
               row_number() OVER (ORDER BY c.embedding <=> $2) AS rnk
        FROM document_chunk c
        WHERE c.organization_id = $1
        ORDER BY c.embedding <=> $2
        LIMIT $5
    ),
    fts AS (
        SELECT c.id,
               row_number() OVER (ORDER BY ts_rank(c.content_tsv, q) DESC) AS rnk
        FROM document_chunk c, websearch_to_tsquery('english', $3) AS q
        WHERE c.organization_id = $1 AND c.content_tsv @@ q
        ORDER BY ts_rank(c.content_tsv, q) DESC
        LIMIT $5
    )
    SELECT c.id, c.document_id, c.page_number, c.chunk_index, c.content,
           1 - (c.embedding <=> $2) AS similarity,
           v.rnk AS vector_rank,
           f.rnk AS text_rank,
           COALESCE(1.0 / ($6 + v.rnk), 0) + COALESCE(1.0 / ($6 + f.rnk), 0) AS rrf
    FROM document_chunk c
    LEFT JOIN vec v ON v.id = c.id
    LEFT JOIN fts f ON f.id = c.id
    WHERE c.organization_id = $1 AND (v.id IS NOT NULL OR f.id IS NOT NULL)
    ORDER BY rrf DESC, similarity DESC
    LIMIT $4
    """


@dataclass(frozen=True)
class ChunkHit:
    chunk_id: UUID
    document_id: UUID
    page_number: int
    chunk_index: int
    content: str
    similarity: float
    vector_rank: int | None
    text_rank: int | None
    rrf_score: float


async def search(
    pool: asyncpg.Pool,
    organization_id: UUID,
    query_embedding: list[float],
    query_text: str,
    candidates: int,
    rrf_k: int,
    limit: int,
) -> list[ChunkHit]:
    vector_literal = "[" + ",".join(repr(value) for value in query_embedding) + "]"
    async with pool.acquire() as conn:
        rows = await conn.fetch(_SQL, organization_id, vector_literal, query_text, limit, candidates, rrf_k)
    return [
        ChunkHit(
            chunk_id=row["id"],
            document_id=row["document_id"],
            page_number=row["page_number"],
            chunk_index=row["chunk_index"],
            content=row["content"],
            similarity=row["similarity"],
            vector_rank=row["vector_rank"],
            text_rank=row["text_rank"],
            rrf_score=row["rrf"],
        )
        for row in rows
    ]
