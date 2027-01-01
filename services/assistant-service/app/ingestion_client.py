"""Calls Ingestion & RAG Service's POST /internal/retrieve for the plain RAG path (the question's
own retrieval, tenant-filtered; Ingestion embeds the query itself)."""

from dataclasses import dataclass
from uuid import UUID

import httpx


@dataclass(frozen=True)
class RetrievedChunk:
    chunk_id: UUID
    document_id: UUID
    page_number: int
    content: str
    similarity: float


@dataclass(frozen=True)
class Retrieval:
    chunks: list[RetrievedChunk]
    best_similarity: float | None

    def is_empty(self) -> bool:
        return not self.chunks


class IngestionClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str):
        self._http = http
        self._base_url = base_url.rstrip("/")

    async def retrieve(self, organization_id: UUID, question: str) -> Retrieval:
        response = await self._http.post(
            f"{self._base_url}/internal/retrieve",
            json={"organizationId": str(organization_id), "question": question},
        )
        response.raise_for_status()
        body = response.json()
        chunks = [
            RetrievedChunk(
                chunk_id=UUID(c["chunkId"]),
                document_id=UUID(c["documentId"]),
                page_number=c["pageNumber"],
                content=c["content"],
                similarity=c["similarity"],
            )
            for c in body["chunks"]
        ]
        return Retrieval(chunks, body.get("bestSimilarity"))
