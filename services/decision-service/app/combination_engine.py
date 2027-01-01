"""Three-valued combination, ported from CombinationEngine.java. ALL_OF is FALSE as soon as one
input is FALSE, even when others are UNKNOWN; ANY_OF is TRUE as soon as one is TRUE. Each result
carries the decision keys that determined it, so the verdict can name its reasons."""

from dataclasses import dataclass
from enum import Enum

from app import expr as expr_mod
from app.decision_result import DecisionResult, Status


class Tri(str, Enum):
    TRUE = "TRUE"
    FALSE = "FALSE"
    UNKNOWN = "UNKNOWN"

    def negate(self) -> "Tri":
        if self is Tri.TRUE:
            return Tri.FALSE
        if self is Tri.FALSE:
            return Tri.TRUE
        return Tri.UNKNOWN

    @staticmethod
    def of(value: bool) -> "Tri":
        return Tri.TRUE if value else Tri.FALSE


@dataclass(frozen=True)
class Combined:
    value: Tri
    because: frozenset[str]


def evaluate(node: expr_mod.Expr, decisions: dict[str, DecisionResult]) -> Combined:
    if isinstance(node, expr_mod.Ref):
        return _leaf(node.key, decisions, lambda d: Tri.of(d.value == "TRUE"))
    if isinstance(node, expr_mod.Equals):
        return _leaf(
            node.key, decisions,
            lambda d: Tri.of((d.value is not None and node.value.lower() == d.value.lower()) != node.negated),
        )
    if isinstance(node, expr_mod.In):
        lowered = {v.lower() for v in node.values}
        return _leaf(node.key, decisions, lambda d: Tri.of(d.value is not None and d.value.lower() in lowered))
    if isinstance(node, expr_mod.Not):
        inner = evaluate(node.arg, decisions)
        return Combined(inner.value.negate(), inner.because)
    if isinstance(node, expr_mod.AllOf):
        return _junction(node.args, decisions, Tri.FALSE, Tri.TRUE)
    if isinstance(node, expr_mod.AnyOf):
        return _junction(node.args, decisions, Tri.TRUE, Tri.FALSE)
    raise TypeError(f"unhandled Expr node: {node!r}")


def _junction(args: list[expr_mod.Expr], decisions: dict[str, DecisionResult], dominant: Tri, identity: Tri) -> Combined:
    """ALL_OF: dominant FALSE, identity TRUE. ANY_OF: dominant TRUE, identity FALSE. Any dominant
    input decides; all identity inputs give identity; otherwise UNKNOWN because of the unknown
    inputs."""
    dominant_keys: set[str] = set()
    unknown_keys: set[str] = set()
    all_keys: set[str] = set()
    for arg in args:
        combined = evaluate(arg, decisions)
        all_keys |= combined.because
        if combined.value == dominant:
            dominant_keys |= combined.because
        elif combined.value == Tri.UNKNOWN:
            unknown_keys |= combined.because
    if dominant_keys:
        return Combined(dominant, frozenset(dominant_keys))
    if not unknown_keys:
        return Combined(identity, frozenset(all_keys))
    return Combined(Tri.UNKNOWN, frozenset(unknown_keys))


def _leaf(key: str, decisions: dict[str, DecisionResult], decided) -> Combined:
    d = decisions.get(key)
    value = decided(d) if d is not None and d.status == Status.DECIDED else Tri.UNKNOWN
    return Combined(value, frozenset({key}))
