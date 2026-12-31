"""Finds the chunks of one organization's knowledge base that best match a question (hybrid
vector + keyword), ported from RetrievalService.java. Retrieval guard: if the best vector match is
below the similarity floor, nothing is returned and the caller answers "not in the knowledge base"
without calling the LLM."""

from dataclasses import dataclass
from uuid import UUID

import asyncpg

from app import retrieval_repository
from app.config import Settings
from app.embeddings import EmbeddingClient
from app.retrieval_repository import ChunkHit


@dataclass(frozen=True)
class Retrieval:
    chunks: list[ChunkHit]
    best_similarity: float

    def is_empty(self) -> bool:
        return not self.chunks


class RetrievalService:
    def __init__(self, settings: Settings, pool: asyncpg.Pool, embedding_client: EmbeddingClient):
        self._settings = settings
        self._pool = pool
        self._embedding_client = embedding_client

    async def retrieve(self, organization_id: UUID, question: str) -> Retrieval:
        query_embedding = await self._embedding_client.embed_one(self._settings.embedding_query_prefix + question)
        hits = await retrieval_repository.search(
            self._pool,
            organization_id,
            query_embedding,
            question,
            self._settings.candidates_per_branch,
            self._settings.rrf_k,
            self._settings.top_k,
        )

        best_similarity = max((hit.similarity for hit in hits), default=0.0)
        if best_similarity < self._settings.similarity_floor:
            return Retrieval([], best_similarity)
        # Keep vector matches above the floor, and exact keyword matches (names, codes, numbers)
        # even if lower.
        relevant = [
            hit for hit in hits
            if hit.similarity >= self._settings.similarity_floor or hit.text_rank is not None
        ]
        return Retrieval(relevant, best_similarity)
