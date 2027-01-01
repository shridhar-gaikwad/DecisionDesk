"""One decision as the combiner sees it, ported from DecisionResult.java. Never dropped: failed or
uncertain decisions keep their status."""

from dataclasses import dataclass
from enum import Enum
from uuid import UUID


class Status(str, Enum):
    DECIDED = "DECIDED"
    UNCERTAIN = "UNCERTAIN"
    MISSING_FACT = "MISSING_FACT"  # a fact the decision needs was not stated by the visitor
    NO_POLICY = "NO_POLICY"  # no policy text was retrieved for the condition
    FAILED = "FAILED"  # System 1 timed out or failed after the retry


@dataclass(frozen=True)
class ChunkSource:
    chunk_id: UUID
    document_id: UUID
    page_number: int
    content: str
    similarity: float


@dataclass(frozen=True)
class DecisionResult:
    key: str
    type: str
    status: Status
    value: str | None  # DECIDED only: TRUE/FALSE for a BOOLEAN, the option key for a CHOICE
    confidence: float  # probability of `value` (rule decisions: 1.0)
    adapter: str  # "system1", "rule" or "none"
    detail: str | None  # short reason for a non-DECIDED status (missing facts, error text)
    sources: list[ChunkSource]  # the chunks the decision was made from (citations point here)

    @staticmethod
    def not_decided(key: str, type_: str, status: Status, detail: str | None, sources: list[ChunkSource]) -> "DecisionResult":
        return DecisionResult(key, type_, status, None, 0.0, "none", detail, sources)
