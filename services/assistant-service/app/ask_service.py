"""Visitor question -> answer, ported from AskService.java. The tenant comes only from the
assistant token. Grounded RAG path: retrieve (tenant-filtered) -> retrieval guard -> LLM answer
from numbered sources -> keep only citations of retrieved chunks. Decision questions ("am I
eligible...?") first go through DecisionPipeline (LLM plan -> Decision Service -> LLM explain);
other questions, or an invalid plan, use RAG."""

import logging
import re
import time
from dataclasses import dataclass
from uuid import UUID

from app.answer_generator import AnswerGenerator, GeneratedAnswer, SourceChunk
from app.decision_pipeline import DecisionPipeline
from app.documents_client import DocumentsClient, ResolvedAssistant
from app.errors import ApiError, ErrorCode
from app.ingestion_client import IngestionClient
from app.models import AnswerOutcome, Citation, DecisionTrace
from app.question_log_client import QuestionLogClient

logger = logging.getLogger(__name__)

MAX_QUESTION_LENGTH = 1000
_FALLBACK_REFERENCES = 2
_RAG_TRACE = DecisionTrace(
    path="rag", question_type=None, facts={}, decisions=[], combine=None, verdict=None, reasons=[], stage_ms={}
)


@dataclass(frozen=True)
class AskResult:
    answer: str
    outcome: AnswerOutcome
    references: list[Citation]
    trace: DecisionTrace | None


class AskService:
    def __init__(
        self,
        documents: DocumentsClient,
        ingestion: IngestionClient,
        generator: AnswerGenerator,
        pipeline: DecisionPipeline,
        question_log: QuestionLogClient,
    ):
        self._documents = documents
        self._ingestion = ingestion
        self._generator = generator
        self._pipeline = pipeline
        self._question_log = question_log

    async def ask(self, token: str | None, raw_question: str | None, session_id: str | None) -> AskResult:
        assistant = await self._documents.resolve(token)
        question = _validate(raw_question)
        started = time.monotonic()

        if not await self._documents.has_ready_documents(assistant.organization_id):
            # Nothing to plan or retrieve against: skip the plan call and the embedding call entirely.
            result = AskResult(_not_in_knowledge_base(assistant), AnswerOutcome.UNANSWERED, [], _RAG_TRACE)
            await self._record(assistant, session_id, question, result.outcome, [], None, started)
            return _with_trace(result, assistant.demo_mode)

        if self._pipeline.enabled():
            try:
                decided = await self._pipeline.answer(
                    assistant.organization_id, question, _not_in_knowledge_base(assistant)
                )
            except Exception as ex:
                logger.warning(
                    "Decision pipeline failed: orgId=%s, assistantId=%s",
                    assistant.organization_id,
                    assistant.assistant_id,
                    exc_info=ex,
                )
                await self._record(assistant, session_id, question, AnswerOutcome.ERROR, [], None, started)
                raise _unavailable() from ex
            if decided is not None:
                await self._record(
                    assistant, session_id, question, decided.outcome, decided.references,
                    decided.best_similarity, started,
                )
                return _with_trace(
                    AskResult(decided.answer, decided.outcome, decided.references, decided.trace),
                    assistant.demo_mode,
                )

        try:
            found = await self._ingestion.retrieve(assistant.organization_id, question)
        except Exception as ex:
            logger.warning(
                "Retrieval failed: orgId=%s, assistantId=%s", assistant.organization_id, assistant.assistant_id,
                exc_info=ex,
            )
            await self._record(assistant, session_id, question, AnswerOutcome.ERROR, [], None, started)
            raise _unavailable() from ex

        if found.is_empty():
            result = AskResult(_not_in_knowledge_base(assistant), AnswerOutcome.UNANSWERED, [], _RAG_TRACE)
            await self._record(assistant, session_id, question, result.outcome, [], found.best_similarity, started)
            return _with_trace(result, assistant.demo_mode)

        filenames = await self._documents.filenames(assistant.organization_id, [c.document_id for c in found.chunks])
        source_chunks = [
            SourceChunk(
                chunk_id=c.chunk_id,
                document_id=c.document_id,
                filename=filenames.get(c.document_id, "document.pdf"),
                page_number=c.page_number,
                content=c.content,
                similarity=c.similarity,
            )
            for c in found.chunks
        ]
        try:
            generated = await self._generator.generate(question, source_chunks)
        except Exception as ex:
            logger.warning(
                "Answer generation failed: orgId=%s, assistantId=%s", assistant.organization_id,
                assistant.assistant_id, exc_info=ex,
            )
            await self._record(
                assistant, session_id, question, AnswerOutcome.ERROR, [], found.best_similarity, started
            )
            raise _unavailable() from ex

        result = _to_result(assistant, generated, source_chunks)
        await self._record(
            assistant, session_id, question, result.outcome, result.references, found.best_similarity, started
        )
        return _with_trace(result, assistant.demo_mode)

    async def _record(
        self,
        assistant: ResolvedAssistant,
        session_id: str | None,
        question: str,
        outcome: AnswerOutcome,
        citations: list[Citation],
        best_similarity: float | None,
        started_at: float,
    ) -> None:
        """Usage logging must never break the visitor's answer."""
        latency_ms = round((time.monotonic() - started_at) * 1000)
        try:
            await self._question_log.record(
                assistant.organization_id, assistant.assistant_id, session_id, question, outcome, citations,
                best_similarity, latency_ms,
            )
        except Exception as ex:
            logger.warning("Could not record question: orgId=%s", assistant.organization_id, exc_info=ex)
        logger.info(
            "Question answered: orgId=%s, assistantId=%s, outcome=%s, references=%s, ms=%s",
            assistant.organization_id, assistant.assistant_id, outcome, len(citations), latency_ms,
        )


def _with_trace(result: AskResult, demo_mode: bool) -> AskResult:
    """The trace is only ever useful behind the assistant's demo mode, regardless of includeTrace."""
    if demo_mode or result.trace is None:
        return result
    return AskResult(result.answer, result.outcome, result.references, None)


def _to_result(assistant: ResolvedAssistant, generated: GeneratedAnswer, sources: list[SourceChunk]) -> AskResult:
    if not generated.answerable:
        return AskResult(_not_in_knowledge_base(assistant), AnswerOutcome.UNANSWERED, [], _RAG_TRACE)
    if not generated.cited_sources or not generated.answer.strip():
        # Answer without valid citations cannot be trusted: point to the closest passages instead.
        closest = _references(sources[: min(_FALLBACK_REFERENCES, len(sources))])
        return AskResult(
            "I found related information, but I couldn't confirm an exact answer. Please check the "
            "referenced pages or contact the organization.",
            AnswerOutcome.NEEDS_REVIEW, closest, _RAG_TRACE,
        )
    cited = [sources[i] for i in generated.cited_sources]
    return AskResult(generated.answer, AnswerOutcome.ANSWERED, _references(cited), _RAG_TRACE)


def _references(chunks: list[SourceChunk]) -> list[Citation]:
    """File + page, de-duplicated, in citation order."""
    seen: set[tuple[str, int]] = set()
    result: list[Citation] = []
    for c in chunks:
        key = (c.filename, c.page_number)
        if key not in seen:
            seen.add(key)
            result.append(Citation(document=c.filename, page=c.page_number))
    return result


def _validate(question: str | None) -> str:
    trimmed = (question or "").strip()
    if not trimmed:
        raise ApiError(ErrorCode.QUESTION_EMPTY, "Please type a question.")
    if len(trimmed) > MAX_QUESTION_LENGTH:
        raise ApiError(ErrorCode.QUESTION_TOO_LONG, "Please keep questions under 1,000 characters.")
    return trimmed


def _not_in_knowledge_base(assistant: ResolvedAssistant) -> str:
    name = re.sub(r"\s*Assistant$", "", assistant.display_name)
    return f"I couldn't find this in the knowledge base. Please try rephrasing, or contact {name} directly."


def _unavailable() -> ApiError:
    return ApiError(ErrorCode.LLM_UNAVAILABLE, "The assistant is temporarily unavailable. Please try again.")
