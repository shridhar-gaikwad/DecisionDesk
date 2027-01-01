"""Step 1 "understand", ported from QuestionPlanner.java: one LLM call at temperature 0 turns the
visitor question into a QuestionPlan. Validated here; on rejection the LLM gets one retry with the
errors, then the caller falls back to the plain RAG path. The LLM plans only: it never decides
whether a condition is met."""

import json
import logging
import re
from dataclasses import dataclass
from typing import Any

from app import expr as expr_mod
from app.models import PlannedDecision, QuestionPlan
from app.ollama_client import OllamaChatClient

logger = logging.getLogger(__name__)

_KEY = re.compile(r"[a-z][a-z0-9_]{0,39}")
_THINK = re.compile(r"<think>.*?</think>", re.DOTALL)
_TYPES = {"DIRECT_INFO", "PROCEDURAL", "COMPARISON", "POLICY", "MULTI_CONDITION_DECISION", "OUT_OF_SCOPE"}

_SYSTEM_PROMPT = """You plan how to answer a visitor's question about an organization's policies. You do NOT answer it and
you do NOT decide anything. Reply with JSON only.

questionType, one of:
- DIRECT_INFO, PROCEDURAL, COMPARISON: a plain information question
- POLICY: "which category / option applies to me?"
- MULTI_CONDITION_DECISION: "am I eligible / allowed / can I ...?" given facts about the visitor
- OUT_OF_SCOPE: not about the organization

For POLICY and MULTI_CONDITION_DECISION also give:
- searchQueries: short search phrases, one per condition
- facts: only values the visitor actually stated (numbers, true/false, short text). Never invent facts.
- decisions (at most 6), each ONE atomic condition, never two joined by "and":
  {"key": "snake_case", "type": "BOOLEAN" or "CHOICE", "instructions": "a yes/no or which-option
   question about the policy and the applicant", "query": index into searchQueries,
   "facts": [fact names it needs], "options": {"KEY": "meaning"} for CHOICE only (2-10 options)}
- combine: how the decisions give the final result, using
  "key" (a BOOLEAN decision), {"op": "ALL_OF"|"ANY_OF", "args": [...]}, {"op": "NOT", "arg": ...},
  {"op": "EQUALS"|"NOT_EQUALS", "key": "choice_key", "value": "OPTION"},
  {"op": "IN", "key": "choice_key", "values": ["OPTION", ...]}

For other types use empty searchQueries, facts, decisions and "combine": null.

Example question: "I'm in year 2 with a GPA of 3.6 and I already have a sports scholarship. Can I get the
merit scholarship?"
Example reply:
{"questionType": "MULTI_CONDITION_DECISION",
 "searchQueries": ["merit scholarship year of study", "merit scholarship minimum GPA",
                   "merit scholarship combined with other scholarships"],
 "facts": {"yearOfStudy": 2, "gpa": 3.6, "hasSportsScholarship": true},
 "decisions": [
   {"key": "year_ok", "type": "BOOLEAN", "instructions": "Does the student's year of study meet the merit scholarship year requirement?", "query": 0, "facts": ["yearOfStudy"]},
   {"key": "gpa_ok", "type": "BOOLEAN", "instructions": "Does the student's GPA meet the merit scholarship minimum GPA?", "query": 1, "facts": ["gpa"]},
   {"key": "stacking", "type": "CHOICE", "instructions": "How does the policy treat a student who already holds another scholarship?", "query": 2, "facts": ["hasSportsScholarship"],
    "options": {"ALLOWED": "can hold both", "REDUCED": "allowed with a reduced amount", "NOT_ALLOWED": "cannot hold both"}}],
 "combine": {"op": "ALL_OF", "args": ["year_ok", "gpa_ok", {"op": "NOT_EQUALS", "key": "stacking", "value": "NOT_ALLOWED"}]}}
"""


@dataclass(frozen=True)
class ValidPlan:
    plan: QuestionPlan
    combine: expr_mod.Expr | None


class QuestionPlanner:
    def __init__(self, chat: OllamaChatClient, temperature: float, max_decisions: int):
        self._chat = chat
        self._temperature = temperature
        self._max_decisions = max_decisions

    async def plan(self, question: str) -> ValidPlan | None:
        """A validated plan, or None when the model fails twice (the caller then uses the RAG path)."""
        messages: list[dict[str, str]] = [{"role": "user", "content": f"Visitor question:\n{question}"}]
        for attempt in range(1, 3):
            text = await self._chat.chat(_SYSTEM_PROMPT, messages, self._temperature)
            errors: list[str] = []
            plan = self._parse_and_validate(text, question, errors)
            if plan is not None:
                return plan
            logger.info("Question plan rejected (attempt %s): %s", attempt, errors)
            messages.append({"role": "assistant", "content": text or ""})
            messages.append({
                "role": "user",
                "content": "The plan is invalid: " + "; ".join(errors) + ". Reply again with corrected JSON only.",
            })
        return None

    def _parse_and_validate(self, text: str | None, question: str, errors: list[str]) -> ValidPlan | None:
        body = _THINK.sub("", text or "")
        start = body.find("{")
        end = body.rfind("}")
        if start < 0 or end <= start:
            errors.append("reply is not JSON")
            return None
        try:
            raw = json.loads(body[start : end + 1])
        except ValueError:
            errors.append("reply is not valid JSON for the plan shape")
            return None
        if not isinstance(raw, dict):
            errors.append("reply is not valid JSON for the plan shape")
            return None

        question_type = str(raw.get("questionType") or "").strip().upper()
        if question_type not in _TYPES:
            errors.append(f"unknown questionType {raw.get('questionType')}")
            return None

        facts = raw.get("facts")
        facts = facts if isinstance(facts, dict) else {}
        search_queries = [str(q) for q in raw.get("searchQueries") or [] if isinstance(raw.get("searchQueries"), list)]
        decisions = _normalize_fact_names(_parse_decisions(raw.get("decisions")), facts)
        plan = QuestionPlan(
            question_type=question_type,
            search_queries=search_queries,
            facts=facts,
            decisions=decisions,
            combine=raw.get("combine"),
        )
        if not plan.needs_decisions():
            return ValidPlan(plan, None)
        combine = self._validate_decisions(plan, question, errors)
        return ValidPlan(plan, combine) if not errors else None

    def _validate_decisions(
        self, plan: QuestionPlan, question: str, errors: list[str]
    ) -> expr_mod.Expr | None:
        decisions = plan.decisions
        if len(decisions) > self._max_decisions:
            errors.append(f"more than {self._max_decisions} decisions")

        question_lower = question.lower()
        for name, value in plan.facts.items():
            if not _fact_in_question(value, question_lower):
                errors.append(f"fact {name}={value} is not stated in the question")

        by_key: dict[str, PlannedDecision] = {}
        for d in decisions:
            key = (d.key or "").strip()
            if not _KEY.fullmatch(key):
                errors.append(f"decision key '{d.key}' must be snake_case")
                continue
            if key in by_key:
                errors.append(f"duplicate decision key {key}")
            by_key[key] = d
            d_type = (d.type or "").upper()
            if d_type not in ("BOOLEAN", "CHOICE"):
                errors.append(f"{key}: type must be BOOLEAN or CHOICE")
            if d_type == "CHOICE" and (not d.options or not (2 <= len(d.options) <= 10)):
                errors.append(f"{key}: CHOICE needs 2-10 options")
            if not d.instructions or not d.instructions.strip() or len(d.instructions) > 300:
                errors.append(f"{key}: instructions are required (max 300 characters)")
            if d.query is None or d.query < 0 or d.query >= len(plan.search_queries):
                errors.append(f"{key}: query must index searchQueries")
            facts_needed = d.facts or []
            if len(facts_needed) >= 2 and d.instructions and " and " in d.instructions.lower():
                errors.append(f"{key}: looks like two conditions in one; split it")
            for f in facts_needed:
                if not _fact_exists(f, plan.facts):
                    errors.append(
                        f"{key}: references fact '{f}' that is not in facts (it may have been split "
                        f"or misspelled; use one of {list(plan.facts.keys())})"
                    )

        combine_node: Any = plan.combine
        if combine_node is None and len(decisions) == 1:
            combine_node = decisions[0].key
        if combine_node is None:
            errors.append("combine is required with more than one decision")
            return None
        try:
            combine = expr_mod.parse(combine_node)
        except expr_mod.ExprError as ex:
            errors.append(f"combine: {ex}")
            return None
        _validate_refs(combine, by_key, errors)
        return combine


def _validate_refs(expr: expr_mod.Expr, by_key: dict[str, PlannedDecision], errors: list[str]) -> None:
    if isinstance(expr, expr_mod.Ref):
        d = by_key.get(expr.key)
        if d is None:
            errors.append(f"combine references unknown key {expr.key}")
        elif (d.type or "").upper() != "BOOLEAN" and len(by_key) > 1:
            errors.append(f"combine uses CHOICE {expr.key} as a boolean; use EQUALS or IN")
    elif isinstance(expr, expr_mod.Equals):
        _check_options(expr.key, {expr.value}, by_key, errors)
    elif isinstance(expr, expr_mod.In):
        _check_options(expr.key, set(expr.values), by_key, errors)
    elif isinstance(expr, expr_mod.Not):
        _validate_refs(expr.arg, by_key, errors)
    elif isinstance(expr, (expr_mod.AllOf, expr_mod.AnyOf)):
        for arg in expr.args:
            _validate_refs(arg, by_key, errors)


def _check_options(key: str, values: set[str], by_key: dict[str, PlannedDecision], errors: list[str]) -> None:
    d = by_key.get(key)
    if d is None or not d.options or (d.type or "").upper() != "CHOICE":
        errors.append(f"combine compares {key}, which is not a CHOICE decision")
        return
    known = {k.upper() for k in d.options}
    for v in values:
        if v.upper() not in known:
            errors.append(f"combine uses unknown option {v} of {key}")


def _fact_in_question(value: Any, question_lower: str) -> bool:
    """Numbers and text must appear in the question; true/false facts are inferred from wording
    and allowed."""
    if value is None or isinstance(value, bool):
        return True
    if isinstance(value, (int, float)):
        plain = _strip_trailing_zeros(value)
        return plain in question_lower or str(value) in question_lower
    text = str(value).strip().lower()
    return text == "" or text in ("true", "false") or text in question_lower


def _strip_trailing_zeros(value: float) -> str:
    text = f"{value:.10f}".rstrip("0").rstrip(".")
    return text if text else "0"


def _parse_decisions(raw: Any) -> list[PlannedDecision]:
    if not isinstance(raw, list):
        return []
    decisions = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        options = item.get("options")
        facts = item.get("facts")
        decisions.append(
            PlannedDecision(
                key=item.get("key"),
                type=item.get("type"),
                instructions=item.get("instructions"),
                options=options if isinstance(options, dict) else None,
                query=item.get("query") if isinstance(item.get("query"), int) else None,
                facts=[str(f) for f in facts] if isinstance(facts, list) else [],
            )
        )
    return decisions


def _normalize_fact_names(decisions: list[PlannedDecision], facts: dict[str, Any]) -> list[PlannedDecision]:
    """The LLM can spell a decision's needed fact with different casing than the top-level facts
    map key (e.g. "gPA" vs "gpa"); rewriting it to the facts map's own casing keeps Decision
    Service's rule adapter and System 1 state consistent, instead of leaking the mismatch into
    every consumer."""
    if not facts:
        return decisions
    normalized = []
    for d in decisions:
        if not d.facts:
            normalized.append(d)
            continue
        canonical = [_canonical_fact_name(f, facts) for f in d.facts]
        normalized.append(d.model_copy(update={"facts": canonical}))
    return normalized


def _canonical_fact_name(name: str, facts: dict[str, Any]) -> str:
    if name in facts:
        return name
    for k in facts:
        if k.lower() == name.lower():
            return k
    return name


def _fact_exists(name: str, facts: dict[str, Any]) -> bool:
    if name in facts:
        return True
    return any(k.lower() == name.lower() for k in facts)
