"""Reports processing results back to Documents Service, which owns the document table. Best-effort:
if the callback fails, Ingestion has still done its job (chunks are committed or the failure is
logged); Documents Service's own /internal/documents/ready check is the fallback source of truth."""

import logging
from uuid import UUID

import httpx

from app.models import DocumentStatus

logger = logging.getLogger(__name__)


class DocumentsClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str):
        self._http = http
        self._base_url = base_url.rstrip("/")

    async def report_status(
        self, document_id: UUID, status: DocumentStatus, chunk_count: int = 0, error_code: str | None = None
    ) -> None:
        try:
            response = await self._http.post(
                f"{self._base_url}/internal/documents/{document_id}/status",
                json={"status": status.value, "chunkCount": chunk_count, "errorCode": error_code},
            )
            response.raise_for_status()
        except httpx.HTTPError as exc:
            logger.warning("Documents Service did not accept status for documentId=%s: %s", document_id, exc)
