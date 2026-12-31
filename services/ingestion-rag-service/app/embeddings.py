"""Embedding generation via Ollama (nomic-embed-text by default), ported from DocumentProcessor's
embed(): what gets embedded is "search_document: {filename} — p.{n}: {chunk}" — the small header
ties a passage to its document; the stored chunk text stays without it."""

import httpx


class EmbeddingError(RuntimeError):
    pass


class EmbeddingClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str, model: str, expected_dimensions: int):
        self._http = http
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._expected_dimensions = expected_dimensions

    async def embed_batch(self, texts: list[str]) -> list[list[float]]:
        response = await self._http.post(
            f"{self._base_url}/api/embed",
            json={"model": self._model, "input": texts},
        )
        response.raise_for_status()
        vectors = response.json()["embeddings"]
        for vector in vectors:
            if len(vector) != self._expected_dimensions:
                raise EmbeddingError(
                    f"Embedding has {len(vector)} dimensions; expected {self._expected_dimensions}"
                )
        return vectors

    async def embed_one(self, text: str) -> list[float]:
        return (await self.embed_batch([text]))[0]
