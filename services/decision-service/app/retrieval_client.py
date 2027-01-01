"""Calls Ingestion & RAG Service's POST /internal/retrieve per decision's own search query, since
each decision needs its own policy clause (tenant-filtered), not the question's own retrieval."""

from uuid import UUID

import httpx

from app.decision_result import ChunkSource


class RetrievalClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str):
        self._http = http
        self._base_url = base_url.rstrip("/")

    async def retrieve(self, organization_id: UUID, query: str) -> list[ChunkSource]:
        response = await self._http.post(
            f"{self._base_url}/internal/retrieve",
            json={"organizationId": str(organization_id), "question": query},
        )
        response.raise_for_status()
        body = response.json()
        return [
            ChunkSource(
                chunk_id=UUID(chunk["chunkId"]),
                document_id=UUID(chunk["documentId"]),
                page_number=chunk["pageNumber"],
                content=chunk["content"],
                similarity=chunk["similarity"],
            )
            for chunk in body["chunks"]
        ]
