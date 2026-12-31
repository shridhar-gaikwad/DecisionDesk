"""Request/response shapes. Field names/aliases match the JSON Documents Service's Java records
produce and expect (Jackson's default camelCase), since these two services talk plain REST+JSON."""

from enum import Enum
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class DocumentStatus(str, Enum):
    PROCESSING = "PROCESSING"
    READY = "READY"
    FAILED = "FAILED"


class IngestRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    document_id: UUID = Field(alias="documentId")
    organization_id: UUID = Field(alias="organizationId")
    storage_path: str = Field(alias="storagePath")
    original_filename: str = Field(alias="originalFilename")


class StatusReport(BaseModel):
    """Sent back to Documents Service's POST /internal/documents/{id}/status."""

    model_config = ConfigDict(populate_by_name=True)

    status: DocumentStatus
    chunk_count: int = Field(alias="chunkCount", default=0)
    error_code: str | None = Field(alias="errorCode", default=None)
