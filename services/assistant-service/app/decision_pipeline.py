"""The LLM plans, Decision Service decides, the LLM explains, ported from DecisionPipeline.java.
Returns None when the question is not a decision question or the plan is invalid twice: the
caller then answers with the plain RAG path. The verdict is fixed before the explain call; an
answer that contradicts it is regenerated once, then sent for review."""

import logging
import re
import time
from dataclasses import dataclass
from typing import Any
from uuid import UUID

from app.answer_generator import AnswerGenerator, SourceChunk
from app.decision_client import DecisionClient, DecisionResultView, DecisionSource
from app.documents_client import DocumentsClient
from app.models import AnswerOutcome, Citation, DecisionTrace, DecisionTraceStep, QuestionPlan
from app.question_planner import QuestionPlanner

logger = logging.getLogger(__name__)

_SAYS_ELIGIBLE = re.compile(
    r"\byou (?:are|would be|will be|'re) (?:eligible|qualified)\b|\byou (?:qualify|can apply|meet all)\b",
    re.IGNORECASE,
)
_SAYS_NOT_ELIGIBLE = re.compile(
    r"\bnot eligible\b|\bineligible\b|\b(?:do|does|would) not qualify\b|\bdon't qualify\b|\bcannot apply\b",
    re.IGNORECASE,
)

_EXPLAIN_VERDICTS = {"ELIGIBLE", "NOT_ELIGIBLE", "CATEGORY", "INSUFFICIENT_INFORMATION"}


@dataclass(frozen=True)
class _Answer:
    answer: str
    outcome: AnswerOutcome
    references: list[Citation]


@dataclass(frozen=True)
class PipelineAnswer:
    answer: str
    outcome: AnswerOutcome
    references: list[Citation]
    trace: DecisionTrace | None
    best_similarity: float | None


class DecisionPipeline:
    def __init__(
        self,
        planner: QuestionPlanner,
        decision_client: DecisionClient,
        documents_client: DocumentsClient,
        generator: AnswerGenerator,
        enabled: bool,
    ):
        self._planner = planner
        self._decisions = decision_client
        self._documents = documents_client
        self._generator = generator
        self._enabled = enabled

    def enabled(self) -> bool:
        return self._enabled

    async def answer(self, organization_id: UUID, question: str, not_found_reply: str) -> PipelineAnswer | None:
        stage_ms: dict[str, int] = {}
        started = time.monotonic()
        planned = await self._planner.plan(question)
        stage_ms["understand"] = round((time.monotonic() - started) * 1000)
        if planned is None or not planned.plan.needs_decisions():
            logger.info(
                "Decision pipeline: RAG path, questionType=%s",
                planned.plan.question_type if planned else "INVALID_PLAN",
            )
            return None

        plan = planned.plan
        started = time.monotonic()
        result = await self._decisions.decide(organization_id, plan)
        stage_ms["retrieveAndDecide"] = round((time.monotonic() - started) * 1000)

        by_key = {d.key: d for d in result.decisions}
        because = [by_key[k] for k in result.because if k in by_key]
        sources = _unique_sources(result.decisions)

        started = time.monotonic()
        if result.verdict in _EXPLAIN_VERDICTS:
            resolved = await self._explain(organization_id, question, plan, result.verdict, because, sources)
        elif result.verdict == "NO_POLICY_FOUND":
            resolved = _Answer(not_found_reply, AnswerOutcome.UNANSWERED, [])
        elif result.verdict == "NEEDS_REVIEW":
            resolved = _Answer(
                "I found the relevant policy, but I couldn't decide this with enough confidence. "
                "Please check the referenced pages or contact the organization.",
                AnswerOutcome.NEEDS_REVIEW,
                await self._citations_for(organization_id, sources),
            )
        else:  # UNAVAILABLE
            resolved = _Answer(
                "I can't evaluate this right now. The referenced pages contain the relevant policy; "
                "please check them or try again later.",
                AnswerOutcome.NEEDS_REVIEW,
                await self._citations_for(organization_id, sources),
            )
        stage_ms["explain"] = round((time.monotonic() - started) * 1000)

        trace = DecisionTrace(
            path="decision",
            question_type=plan.question_type,
            facts=plan.facts,
            decisions=_steps(plan, result.decisions),
            combine=plan.combine,
            verdict=result.verdict,
            reasons=[_reason(r) for r in because],
            stage_ms=stage_ms,
        )
        logger.info(
            "Decision pipeline: verdict=%s, decisions=%s, outcome=%s",
            result.verdict,
            [f"{r.key}:{r.status}" for r in result.decisions],
            resolved.outcome,
        )
        return PipelineAnswer(
            resolved.answer, resolved.outcome, resolved.references, trace, _best_similarity(result.decisions)
        )

    async def _explain(
        self,
        organization_id: UUID,
        question: str,
        plan: QuestionPlan,
        verdict: str,
        because: list[DecisionResultView],
        sources: list[DecisionSource],
    ) -> _Answer:
        if not sources:
            return _Answer("I couldn't find the policy needed to answer this.", AnswerOutcome.UNANSWERED, [])
        filenames = await self._documents.filenames(organization_id, [s.document_id for s in sources])
        source_chunks = [
            SourceChunk(
                chunk_id=s.chunk_id,
                document_id=s.document_id,
                filename=filenames.get(s.document_id, "document.pdf"),
                page_number=s.page_number,
                content=s.content,
                similarity=s.similarity,
            )
            for s in sources
        ]
        decision_block = _decision_block(plan, verdict, because)
        for attempt in range(1, 3):
            generated = await self._generator.explain(question, source_chunks, decision_block)
            if not generated.answerable or not generated.answer.strip() or not generated.cited_sources:
                break
            if _contradicts(verdict, generated.answer):
                logger.info("Explanation contradicts verdict %s (attempt %s)", verdict, attempt)
                continue
            cited = [source_chunks[i] for i in generated.cited_sources]
            return _Answer(generated.answer, AnswerOutcome.ANSWERED, _dedupe_citations(cited))
        fallback = source_chunks[: min(2, len(source_chunks))]
        return _Answer(
            "I found the relevant policy, but I couldn't confirm an exact answer. Please check the "
            "referenced pages or contact the organization.",
            AnswerOutcome.NEEDS_REVIEW,
            _dedupe_citations(fallback),
        )

    async def _citations_for(self, organization_id: UUID, sources: list[DecisionSource]) -> list[Citation]:
        if not sources:
            return []
        filenames = await self._documents.filenames(organization_id, [s.document_id for s in sources])
        seen: set[tuple[str, int]] = set()
        result: list[Citation] = []
        for s in sources:
            filename = filenames.get(s.document_id, "document.pdf")
            key = (filename, s.page_number)
            if key not in seen:
                seen.add(key)
                result.append(Citation(document=filename, page=s.page_number))
        return result


def _unique_sources(decisions: list[DecisionResultView]) -> list[DecisionSource]:
    unique: dict[UUID, DecisionSource] = {}
    for r in decisions:
        for s in r.sources:
            unique.setdefault(s.chunk_id, s)
    return list(unique.values())


def _dedupe_citations(chunks: list[SourceChunk]) -> list[Citation]:
    seen: set[tuple[str, int]] = set()
    result: list[Citation] = []
    for c in chunks:
        key = (c.filename, c.page_number)
        if key not in seen:
            seen.add(key)
            result.append(Citation(document=c.filename, page=c.page_number))
    return result


def _decision_block(plan: QuestionPlan, verdict: str, because: list[DecisionResultView]) -> str:
    """The fixed facts the explain call must state (no probabilities: the visitor needs the
    result and why)."""
    lines: list[str] = []
    if verdict == "ELIGIBLE":
        lines.append("Result: ELIGIBLE. All conditions are met.")
    elif verdict == "NOT_ELIGIBLE":
        lines.append("Result: NOT ELIGIBLE. These conditions are not met:")
    elif verdict == "CATEGORY":
        lines.append("Result: the policy option that applies is shown below.")
    else:
        missing = _missing_facts(because)
        lines.append(
            "Result: CANNOT DECIDE YET. Information the visitor did not give: "
            + ", ".join(missing)
            + ". Ask the visitor for it."
        )
    planned = {d.key: d for d in plan.decisions}
    for r in because:
        d = planned.get(r.key)
        if r.status != "DECIDED" or d is None:
            continue
        if r.type == "CHOICE":
            value = f"{r.value} ({(d.options or {}).get(r.value, '')})"
        else:
            value = "yes" if r.value == "TRUE" else "no"
        lines.append(f"- {d.instructions} -> {value}")
    if plan.facts:
        lines.append(f"Facts the visitor stated: {plan.facts}")
    return "\n".join(lines).strip()


def _missing_facts(because: list[DecisionResultView]) -> list[str]:
    missing: list[str] = []
    seen: set[str] = set()
    for r in because:
        if r.status == "MISSING_FACT" and r.detail:
            for name in r.detail.split(","):
                name = name.strip()
                if name and name not in seen:
                    seen.add(name)
                    missing.append(name)
    return missing


def _reason(r: DecisionResultView) -> str:
    text = f"{r.key}: {r.status}"
    if r.value:
        text += f" {r.value}"
    if r.detail:
        text += f" ({r.detail})"
    return text


def _steps(plan: QuestionPlan, decisions: list[DecisionResultView]) -> list[DecisionTraceStep]:
    # Uses document_id rather than a resolved filename (unlike Java's "File.pdf p.N"): the trace
    # is diagnostic-only (shown behind demo mode), and resolving filenames here would mean a
    # second Documents Service round trip beyond the one _explain()/_citations_for() already make.
    instructions = {d.key: d.instructions for d in plan.decisions}
    return [
        DecisionTraceStep(
            key=r.key,
            type=r.type,
            instructions=instructions.get(r.key),
            status=r.status,
            value=r.value,
            confidence=round(r.confidence, 3),
            adapter=r.adapter,
            detail=r.detail,
            sources=[f"{s.document_id} p.{s.page_number}" for s in r.sources],
        )
        for r in decisions
    ]


def _contradicts(verdict: str, answer: str) -> bool:
    if verdict == "NOT_ELIGIBLE":
        return bool(_SAYS_ELIGIBLE.search(answer)) and not _SAYS_NOT_ELIGIBLE.search(answer)
    if verdict == "ELIGIBLE":
        return bool(_SAYS_NOT_ELIGIBLE.search(answer))
    return False


def _best_similarity(decisions: list[DecisionResultView]) -> float | None:
    best: float | None = None
    for r in decisions:
        for s in r.sources:
            if best is None or s.similarity > best:
                best = s.similarity
    return best
