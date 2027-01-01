"""Laya's window is small (512 tokens), so each decision gets only the best 1-3 sentences of its
clauses, ranked by word overlap with the decision's instructions and query, kept in document
order. Ported from DecisionService.compactPolicy()."""

import regex as re

from app.decision_result import ChunkSource

_STOP_WORDS = {
    "the", "a", "an", "of", "to", "and", "or", "is", "are", "does", "do", "for", "in", "on",
    "with", "what", "how", "student", "students", "applicant", "policy", "meet", "meets",
    "requirement", "that", "this", "their", "s",
}
_SENTENCE_SPLIT = re.compile(r"(?<=[.!?;])\s+")
_WORD_SPLIT = re.compile(r"[^\p{L}\p{N}.]+")
_LEADING_TRAILING_DOTS = re.compile(r"^\.+|\.+$")


def compact_policy(sources: list[ChunkSource], focus: str, max_chars: int) -> str:
    focus_words = _words(focus)
    sentences: list[str] = []
    for chunk in sources:
        collapsed = re.sub(r"\s+", " ", chunk.content)
        sentences.extend(_SENTENCE_SPLIT.split(collapsed))

    ranked = sorted(range(len(sentences)), key=lambda i: _overlap(_words(sentences[i]), focus_words), reverse=True)
    chosen = sorted(ranked[: min(3, len(ranked))])

    parts: list[str] = []
    length = 0
    for i in chosen:
        s = sentences[i].strip()
        if length + len(s) + 1 > max_chars:
            break
        parts.append(s)
        length += len(s) + 1
    if not parts and sentences:
        first = sentences[chosen[0] if chosen else 0].strip()
        return first[:max_chars]
    return " ".join(parts)


def _words(text: str) -> set[str]:
    raw = _WORD_SPLIT.split(text.lower())
    cleaned = (_LEADING_TRAILING_DOTS.sub("", w) for w in raw)
    return {w for w in cleaned if w and w not in _STOP_WORDS}


def _overlap(a: set[str], b: set[str]) -> int:
    return len(a & b)
