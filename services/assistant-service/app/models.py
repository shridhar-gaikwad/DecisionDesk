"""Shapes for POST /api/ask (the public visitor endpoint) and the internal question-plan tree.
Field names/aliases on the public shapes match the JSON the React widget and dashboard already
speak (Jackson's default camelCase from the monolith's AskController)."""

from enum import Enum
from typing import Any

from pydantic import BaseModel, ConfigDict, Field


class AnswerOutcome(str, Enum):
    ANSWERED = "ANSWERED"
    UNANSWERED = "UNANSWERED"
    NEEDS_REVIEW = "NEEDS_REVIEW"
    ERROR = "ERROR"


class Citation(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    document: str
    page: int


class DecisionTraceStep(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    key: str
    type: str
    instructions: str | None
    status: str
    value: str | None
    confidence: float
    adapter: str
    detail: str | None
    sources: list[str]


class DecisionTrace(BaseModel):
    """What the pipeline did, returned only when the request asks for it and the assistant is in
    demo mode. No chain-of-thought: only the plan, each decision's status/confidence, the verdict
    and stage timings."""

    model_config = ConfigDict(populate_by_name=True)

    path: str
    question_type: str | None = Field(default=None, alias="questionType")
    facts: dict[str, Any] = Field(default_factory=dict)
    decisions: list[DecisionTraceStep] = Field(default_factory=list)
    combine: Any = None
    verdict: str | None = None
    reasons: list[str] = Field(default_factory=list)
    stage_ms: dict[str, int] = Field(default_factory=dict, alias="stageMs")


class AskRequest(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    assistant_token: str | None = Field(default=None, alias="assistantToken")
    question: str | None = Field(default=None, max_length=5000)
    session_id: str | None = Field(default=None, alias="sessionId", max_length=64)
    include_trace: bool | None = Field(default=None, alias="includeTrace")


class AskResponse(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    answer: str
    outcome: AnswerOutcome
    references: list[Citation]
    trace: DecisionTrace | None = None


class PlannedDecision(BaseModel):
    """One atomic condition for Decision Service. type: BOOLEAN or CHOICE. query: index into
    search_queries. facts: names of the facts (from the question) this decision needs."""

    key: str | None = None
    type: str | None = None
    instructions: str | None = None
    options: dict[str, str] | None = None
    query: int | None = None
    facts: list[str] = Field(default_factory=list)


class QuestionPlan(BaseModel):
    """The LLM's structured reading of a visitor question. It plans; it never decides. combine is
    a small expression tree (maps, lists and strings) that app.expr.parse() turns into typed nodes."""

    question_type: str
    search_queries: list[str] = Field(default_factory=list)
    facts: dict[str, Any] = Field(default_factory=dict)
    decisions: list[PlannedDecision] = Field(default_factory=list)
    combine: Any = None

    def needs_decisions(self) -> bool:
        return bool(self.decisions) and self.question_type in ("MULTI_CONDITION_DECISION", "POLICY")
