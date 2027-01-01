"""Calls Decision Service's POST /internal/decide once per decision question, after this service's
own LLM "understand" step has produced and validated a plan. Decision Service already runs System
1, the rule adapter, the combination logic and the verdict mapping; this client only moves the
plan out and the typed result back."""

from dataclasses import dataclass
from uuid import UUID

import httpx

from app.models import QuestionPlan


@dataclass(frozen=True)
class DecisionSource:
    chunk_id: UUID
    document_id: UUID
    page_number: int
    content: str
    similarity: float


@dataclass(frozen=True)
class DecisionResultView:
    key: str
    type: str
    status: str
    value: str | None
    confidence: float
    adapter: str
    detail: str | None
    sources: list[DecisionSource]


@dataclass(frozen=True)
class DecideResult:
    decisions: list[DecisionResultView]
    verdict: str
    because: list[str]
    stage_ms: dict[str, int]


class DecisionClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str):
        self._http = http
        self._base_url = base_url.rstrip("/")

    async def decide(self, organization_id: UUID, plan: QuestionPlan) -> DecideResult:
        payload = {
            "organizationId": str(organization_id),
            "searchQueries": plan.search_queries,
            "facts": plan.facts,
            "decisions": [
                {
                    "key": d.key,
                    "type": d.type,
                    "instructions": d.instructions,
                    "options": d.options,
                    "query": d.query,
                    "facts": d.facts,
                }
                for d in plan.decisions
            ],
            "combine": plan.combine,
        }
        response = await self._http.post(f"{self._base_url}/internal/decide", json=payload)
        response.raise_for_status()
        body = response.json()
        decisions = [
            DecisionResultView(
                key=d["key"],
                type=d["type"],
                status=d["status"],
                value=d.get("value"),
                confidence=d["confidence"],
                adapter=d["adapter"],
                detail=d.get("detail"),
                sources=[
                    DecisionSource(
                        chunk_id=UUID(s["chunkId"]),
                        document_id=UUID(s["documentId"]),
                        page_number=s["pageNumber"],
                        content=s["content"],
                        similarity=s["similarity"],
                    )
                    for s in d["sources"]
                ],
            )
            for d in body["decisions"]
        ]
        return DecideResult(decisions, body["verdict"], body["because"], body.get("stageMs", {}))
