"""Pure numeric comparisons, ported from RuleAdapter.java: when a BOOLEAN decision needs one
numeric fact and the policy text states exactly one threshold ("a GPA of at least 3.5", "year 2 or
above"), Python compares the numbers instead of asking System 1. Two or more thresholds, or none,
means the rule does not apply and System 1 decides."""

import re
from dataclasses import dataclass
from decimal import Decimal

_NUM = r"(\d+(?:\.\d+)?)"
_RULES: list[tuple[re.Pattern, str]] = [
    (re.compile(rf"(?:at least|minimum(?: of)?|not less than|no less than|\u2265)\s*(?:a |an )?(?:\w+ ){{0,3}}?{_NUM}"), ">="),
    (re.compile(rf"{_NUM}\s*(?:\w+ )?or (?:above|higher|more|greater|over)"), ">="),
    (re.compile(rf"(?:at most|maximum(?: of)?|no more than|not more than|up to|\u2264)\s*(?:a |an )?(?:\w+ ){{0,3}}?{_NUM}"), "<="),
    (re.compile(rf"{_NUM}\s*(?:\w+ )?or (?:below|less|fewer|lower|under)"), "<="),
    (re.compile(rf"(?:more than|greater than|above|over|exceeding)\s*(?:a |an )?{_NUM}"), ">"),
    (re.compile(rf"(?:less than|fewer than|below|under)\s*(?:a |an )?{_NUM}"), "<"),
]


@dataclass(frozen=True)
class _Threshold:
    op: str
    value: Decimal


def compare(fact_name: str, fact: object, policy_text: str | None) -> bool | None:
    """TRUE/FALSE when the rule applies; None when System 1 should decide."""
    if not isinstance(fact, (int, float)) or isinstance(fact, bool) or policy_text is None:
        return None
    text = policy_text.lower()
    found: list[_Threshold] = []
    for pattern, op in _RULES:
        for m in pattern.finditer(text):
            if not _near_fact_name(text, m.start(), m.end(), fact_name):
                continue
            threshold = _Threshold(op, Decimal(m.group(1)))
            if threshold not in found:
                found.append(threshold)
    if len(found) != 1:
        return None
    threshold = found[0]
    cmp = Decimal(str(fact)).compare(threshold.value)
    if threshold.op == ">=":
        return cmp >= 0
    if threshold.op == ">":
        return cmp > 0
    if threshold.op == "<=":
        return cmp <= 0
    return cmp < 0


def _near_fact_name(text: str, start: int, end: int, fact_name: str) -> bool:
    """The threshold must sit next to a word of the fact name ("gpa", "year"), so a nearby credit
    limit is not used for a GPA."""
    window = text[max(0, start - 60):min(len(text), end + 30)]
    for word in re.split(r"(?<=[a-z])(?=[A-Z])|_|-|\s+", fact_name):
        w = word.lower()
        if len(w) >= 3 and w not in ("has", "number") and w in window:
            return True
    return False
