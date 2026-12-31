"""Writes chunks with explicit SQL, ported from ChunkRepository.java: the embedding goes into the
pgvector column, and PostgreSQL derives the full-text column, so both semantic and keyword search
work later."""

import uuid
from dataclasses import dataclass
from uuid import UUID

import asyncpg


@dataclass(frozen=True)
class NewChunk:
    page_number: int
    chunk_index: int
    content: str
    token_count: int
    embedding: list[float]


async def delete_by_document(conn: asyncpg.Connection, organization_id: UUID, document_id: UUID) -> None:
    await conn.execute(
        "DELETE FROM document_chunk WHERE organization_id = $1 AND document_id = $2",
        organization_id,
        document_id,
    )


async def insert_all(
    conn: asyncpg.Connection,
    organization_id: UUID,
    document_id: UUID,
    embedding_model: str,
    chunks: list[NewChunk],
) -> None:
    rows = [
        (
            uuid.uuid4(),
            organization_id,
            document_id,
            chunk.page_number,
            chunk.chunk_index,
            chunk.content,
            _vector_literal(chunk.embedding),
            embedding_model,
            chunk.token_count,
        )
        for chunk in chunks
    ]
    await conn.executemany(
        """
        INSERT INTO document_chunk
            (id, organization_id, document_id, page_number, chunk_index, content,
             embedding, embedding_model, token_count)
        VALUES
            ($1, $2, $3, $4, $5, $6, $7::vector, $8, $9)
        """,
        rows,
    )


def _vector_literal(embedding: list[float]) -> str:
    return "[" + ",".join(repr(value) for value in embedding) + "]"
