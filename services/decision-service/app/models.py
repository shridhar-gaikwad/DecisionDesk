"""Request/response shapes for POST /internal/decide, called by Assistant Service once per
decision question with the LLM-produced plan (Assistant Service owns the "understand" LLM step;
this service never calls an LLM, only System 1 and the rule adapter)."""

from typing import Any
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class PlannedDecisionRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    key: str
    type: str  # BOOLEAN or CHOICE
    instructions: str
    options: dict[str, str] | None = None  # CHOICE only
    query: int  # index into searchQueries
    facts: list[str] = Field(default_factory=list)


class DecideRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    organization_id: UUID = Field(alias="organizationId")
    search_queries: list[str] = Field(alias="searchQueries")
    facts: dict[str, Any] = Field(default_factory=dict)
    decisions: list[PlannedDecisionRequest]
    combine: Any  # Expr tree, parsed separately by app.expr.parse


class ChunkSourceResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    chunk_id: UUID = Field(alias="chunkId")
    document_id: UUID = Field(alias="documentId")
    page_number: int = Field(alias="pageNumber")
    content: str
    similarity: float


class DecisionResultResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    key: str
    type: str
    status: str
    value: str | None
    confidence: float
    adapter: str
    detail: str | None
    sources: list[ChunkSourceResponse]


class DecideResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    decisions: list[DecisionResultResponse]
    verdict: str
    because: list[str]
    stage_ms: dict[str, int] = Field(alias="stageMs", default_factory=dict)
