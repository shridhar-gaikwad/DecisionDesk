"""Best-effort usage logging, ported from QuestionLogRepository.java's insert(). Audit Service
(service #3 of the six-service plan) is not built yet, so this posts to its future
/internal/question-log endpoint and is a no-op until a URL is configured; ask_service catches any
failure so logging never breaks a visitor's answer."""

from uuid import UUID

import httpx

from app.models import AnswerOutcome, Citation

_MAX_STORED_QUESTION = 500


class QuestionLogClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str | None):
        self._http = http
        self._base_url = base_url.rstrip("/") if base_url else None

    async def record(
        self,
        organization_id: UUID,
        assistant_id: UUID,
        session_id: str | None,
        question: str,
        outcome: AnswerOutcome,
        citations: list[Citation],
        best_similarity: float | None,
        latency_ms: int,
    ) -> None:
        if not self._base_url:
            return
        stored = question[:_MAX_STORED_QUESTION]
        response = await self._http.post(
            f"{self._base_url}/internal/question-log",
            json={
                "organizationId": str(organization_id),
                "assistantId": str(assistant_id),
                "sessionId": session_id,
                "question": stored,
                "outcome": outcome.value,
                "citations": [c.model_dump(by_alias=False) for c in citations],
                "bestSimilarity": best_similarity,
                "latencyMs": latency_ms,
            },
        )
        response.raise_for_status()
