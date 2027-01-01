"""Verdict mapping, ported from DecisionPipeline.verdict()/Verdict. For UNKNOWN the deciding
inputs' worst status wins."""

from enum import Enum

from app import expr as expr_mod
from app.combination_engine import Combined, Tri
from app.decision_result import DecisionResult, Status


class Verdict(str, Enum):
    ELIGIBLE = "ELIGIBLE"
    NOT_ELIGIBLE = "NOT_ELIGIBLE"
    CATEGORY = "CATEGORY"
    INSUFFICIENT_INFORMATION = "INSUFFICIENT_INFORMATION"
    NO_POLICY_FOUND = "NO_POLICY_FOUND"
    NEEDS_REVIEW = "NEEDS_REVIEW"
    UNAVAILABLE = "UNAVAILABLE"


def verdict(combine: expr_mod.Expr, combined: Combined, by_key: dict[str, DecisionResult]) -> Verdict:
    single_choice = (
        isinstance(combine, expr_mod.Ref)
        and by_key.get(combine.key) is not None
        and by_key[combine.key].type == "CHOICE"
    )
    statuses = {
        by_key[key].status if by_key.get(key) is not None else Status.FAILED
        for key in combined.because
    }
    if single_choice and statuses == {Status.DECIDED}:
        return Verdict.CATEGORY
    if not single_choice and combined.value == Tri.TRUE:
        return Verdict.ELIGIBLE
    if not single_choice and combined.value == Tri.FALSE:
        return Verdict.NOT_ELIGIBLE
    if Status.FAILED in statuses:
        return Verdict.UNAVAILABLE
    if Status.UNCERTAIN in statuses:
        return Verdict.NEEDS_REVIEW
    if Status.MISSING_FACT in statuses:
        return Verdict.INSUFFICIENT_INFORMATION
    return Verdict.NO_POLICY_FOUND
