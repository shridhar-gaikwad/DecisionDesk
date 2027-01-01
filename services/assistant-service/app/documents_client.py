"""Calls Documents Service's /internal/** endpoints: token resolution (the only source of tenant
identity for a visitor request), document readiness, and chunk filenames for citations (the chunk
table has no cross-service FK to document, so Ingestion's /internal/retrieve cannot return one)."""

import re
from dataclasses import dataclass
from uuid import UUID

import httpx

from app.errors import ApiError, ErrorCode

_TOKEN_SHAPE = re.compile(r"[A-Za-z0-9_-]{43}")


@dataclass(frozen=True)
class ResolvedAssistant:
    assistant_id: UUID
    organization_id: UUID
    display_name: str
    welcome_message: str
    demo_mode: bool


def looks_valid(token: str | None) -> bool:
    """Cheap shape check before touching the network: 43 URL-safe base64 characters."""
    return token is not None and len(token) == 43 and bool(_TOKEN_SHAPE.fullmatch(token))


class DocumentsClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str):
        self._http = http
        self._base_url = base_url.rstrip("/")

    async def resolve(self, token: str | None) -> ResolvedAssistant:
        if not looks_valid(token):
            raise _invalid_token()
        response = await self._http.get(f"{self._base_url}/internal/assistants/by-token/{token}")
        if response.status_code in (401, 404):
            raise _invalid_token()
        response.raise_for_status()
        body = response.json()
        return ResolvedAssistant(
            assistant_id=UUID(body["assistantId"]),
            organization_id=UUID(body["organizationId"]),
            display_name=body["displayName"],
            welcome_message=body["welcomeMessage"],
            demo_mode=body["demoMode"],
        )

    async def has_ready_documents(self, organization_id: UUID) -> bool:
        response = await self._http.get(
            f"{self._base_url}/internal/documents/ready", params={"organizationId": str(organization_id)}
        )
        response.raise_for_status()
        return bool(response.json()["hasReadyDocuments"])

    async def filenames(self, organization_id: UUID, document_ids: list[UUID]) -> dict[UUID, str]:
        if not document_ids:
            return {}
        response = await self._http.get(
            f"{self._base_url}/internal/documents/filenames",
            params={"organizationId": str(organization_id), "ids": [str(i) for i in document_ids]},
        )
        response.raise_for_status()
        return {UUID(k): v for k, v in response.json()["filenames"].items()}


def _invalid_token() -> ApiError:
    return ApiError(ErrorCode.ASSISTANT_TOKEN_INVALID, "This assistant link is no longer valid.")
