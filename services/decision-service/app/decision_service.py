"""Steps 3-4 of the decision pipeline, ported from DecisionService.java: per decision, retrieve its
own policy clause (tenant-filtered), build a compact state, then decide with the rule adapter
(numeric comparisons) or System 1. Decisions run concurrently. Thresholds: BOOLEAN P(YES) >= 0.70
-> TRUE, <= 0.30 -> FALSE; CHOICE top >= 0.70 and ahead by >= 0.10; else UNCERTAIN."""

import asyncio
import logging
from uuid import UUID

from app import rule_adapter
from app.config import Settings
from app.decision_result import ChunkSource, DecisionResult, Status
from app.models import DecideRequest, PlannedDecisionRequest
from app.policy_compactor import compact_policy
from app.retrieval_client import RetrievalClient
from app.system_one_client import SystemOneClient, SystemOneError

logger = logging.getLogger(__name__)

_YES_NO = {"YES": "yes, the condition is met", "NO": "no, the condition is not met"}


class DecisionService:
    def __init__(
        self,
        settings: Settings,
        retrieval: RetrievalClient,
        system_one: SystemOneClient,
    ):
        self._settings = settings
        self._retrieval = retrieval
        self._system_one = system_one

    async def decide(self, organization_id: UUID, request: DecideRequest) -> list[DecisionResult]:
        """One result per planned decision, in plan order. Never raises for a single failed decision."""
        tasks = [
            asyncio.wait_for(
                self._decide_one(organization_id, request, decision),
                timeout=self._settings.decision_timeout_seconds,
            )
            for decision in request.decisions
        ]
        results = await asyncio.gather(*tasks, return_exceptions=True)
        return [
            result if isinstance(result, DecisionResult) else self._failed(decision, result)
            for decision, result in zip(request.decisions, results)
        ]

    async def _decide_one(
        self, organization_id: UUID, request: DecideRequest, d: PlannedDecisionRequest
    ) -> DecisionResult:
        type_ = d.type.upper()
        query = request.search_queries[d.query]
        chunks = await self._retrieval.retrieve(organization_id, query)
        sources = chunks[: self._settings.chunks_per_decision]
        if not sources:
            # Never decided from general knowledge.
            return DecisionResult.not_decided(d.key, type_, Status.NO_POLICY, "no policy text found", sources)

        needed = d.facts
        missing = [f for f in needed if _fact_value(request.facts, f) is None]
        if missing:
            return DecisionResult.not_decided(d.key, type_, Status.MISSING_FACT, ", ".join(missing), sources)

        policy = compact_policy(sources, f"{d.instructions} {query}", self._settings.policy_state_chars)
        if type_ == "BOOLEAN" and len(needed) == 1:
            fact = needed[0]
            ruled = rule_adapter.compare(fact, _fact_value(request.facts, fact), policy)
            if ruled is not None:
                return DecisionResult(d.key, type_, Status.DECIDED, "TRUE" if ruled else "FALSE", 1.0, "rule", None, sources)

        applicant = {f: _fact_value(request.facts, f) for f in needed}
        state = {"policy": policy, "applicant": applicant}

        options = _YES_NO if type_ == "BOOLEAN" else (d.options or {})
        try:
            distribution = await self._system_one.choose(d.key, d.instructions, options, state)
        except SystemOneError as exc:
            logger.warning("System 1 unavailable: key=%s, error=%s", d.key, exc)
            # Keep the sources: the visitor still gets the relevant policy text with citations.
            return DecisionResult.not_decided(d.key, type_, Status.FAILED, "decision model unavailable", sources)
        return self._threshold(d.key, type_, distribution, sources)

    def _threshold(
        self, key: str, type_: str, distribution: dict[str, float], sources: list[ChunkSource]
    ) -> DecisionResult:
        decided = self._settings.decided_threshold
        if type_ == "BOOLEAN":
            yes = distribution.get("YES", 0.0)
            if yes >= decided:
                return DecisionResult(key, type_, Status.DECIDED, "TRUE", yes, "system1", None, sources)
            if yes <= 1 - decided:
                return DecisionResult(key, type_, Status.DECIDED, "FALSE", 1 - yes, "system1", None, sources)
            return DecisionResult(key, type_, Status.UNCERTAIN, None, max(yes, 1 - yes), "system1", f"P(YES)={yes:.2f}", sources)

        ranked = sorted(distribution.items(), key=lambda kv: kv[1], reverse=True)
        top_key, top_value = ranked[0]
        second = ranked[1][1] if len(ranked) > 1 else 0.0
        if top_value >= decided and top_value - second >= self._settings.choice_margin:
            return DecisionResult(key, type_, Status.DECIDED, top_key, top_value, "system1", None, sources)
        detail = ", ".join(f"{k}={v:.2f}" for k, v in ranked)
        return DecisionResult(key, type_, Status.UNCERTAIN, None, top_value, "system1", detail, sources)

    @staticmethod
    def _failed(d: PlannedDecisionRequest, exc: BaseException) -> DecisionResult:
        cause = exc.__cause__ or exc
        logger.warning("Decision failed: key=%s, error=%s", d.key, cause)
        detail = "decision model unavailable" if isinstance(cause, SystemOneError) else "error"
        return DecisionResult.not_decided(d.key, d.type.upper(), Status.FAILED, detail, [])


def _fact_value(facts: dict[str, object], name: str) -> object:
    """The LLM plan's decisions can name a fact with different casing than the top-level facts map
    (e.g. "gPA" vs "gpa"); matching case-insensitively avoids a false MISSING_FACT for a value the
    visitor actually gave."""
    if name in facts:
        return facts[name]
    for k, v in facts.items():
        if k.lower() == name.lower():
            return v
    return None
