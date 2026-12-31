"""Removes running headers/footers before chunking, ported from HeaderFooterRemover.java.

A line within the first or last EDGE_LINES lines of a page is a header/footer when the same line
(digits ignored, so page numbers match) sits at the edge of at least half of the pages (min 2).
A bare page-number line at a page edge ("7", "- 7 -", "Page 7 of 12", "7/12") is always removed.
Body text is never touched: only edge lines are candidates. Removed header/footer text is returned
once per document (it may hold the policy name, version or effective date)."""

import math
from dataclasses import dataclass

import regex as re

EDGE_LINES = 3
_MIN_PAGE_SHARE = 0.5
_MAX_LINE_LENGTH = 200

_PAGE_NUMBER = re.compile(
    r"[-\u2013\u2014\s]*(page|p\.|pg\.?)?\s*\d{1,4}\s*((of|/)\s*\d{1,4})?[-\u2013\u2014\s]*",
    re.IGNORECASE,
)
_DIGITS = re.compile(r"\d+")
_SPACES = re.compile(r"\s+")


@dataclass(frozen=True)
class KeptLine:
    text: str
    first_page: int


@dataclass(frozen=True)
class Result:
    pages: list[str]
    header_footer_lines: list[KeptLine]


def remove(pages: list[str]) -> Result:
    lines_per_page = [_lines(page) for page in pages]
    repeated = _repeated_edge_lines(lines_per_page)

    result: list[str] = []
    kept: dict[str, KeptLine] = {}
    for page_index, page_lines in enumerate(lines_per_page):
        edges = _edge_indexes(page_lines)
        drop: set[int] = set()
        for index in edges:
            line = page_lines[index]
            if _is_page_number(line):
                drop.add(index)
            else:
                line_key = _key(line)
                if line_key in repeated:
                    drop.add(index)
                    kept.setdefault(line_key, KeptLine(_SPACES.sub(" ", line.strip()), page_index + 1))
        kept_lines = [line for i, line in enumerate(page_lines) if i not in drop]
        result.append("".join(line + "\n" for line in kept_lines))
    return Result(result, list(kept.values()))


def _repeated_edge_lines(pages: list[list[str]]) -> set[str]:
    if len(pages) < 2:
        return set()
    needed = max(2, math.ceil(len(pages) * _MIN_PAGE_SHARE))
    page_counts: dict[str, int] = {}
    for page_lines in pages:
        seen_on_page: set[str] = set()
        for index in _edge_indexes(page_lines):
            line_key = _key(page_lines[index])
            if line_key and line_key not in seen_on_page:
                seen_on_page.add(line_key)
                page_counts[line_key] = page_counts.get(line_key, 0) + 1
    return {key for key, count in page_counts.items() if count >= needed}


def _edge_indexes(page_lines: list[str]) -> list[int]:
    non_blank = [i for i, line in enumerate(page_lines) if line.strip() != ""]
    edges: list[int] = []
    seen: set[int] = set()
    n = len(non_blank)
    for i in range(min(EDGE_LINES, n)):
        for index in (non_blank[i], non_blank[n - 1 - i]):
            if index not in seen:
                seen.add(index)
                edges.append(index)
    return edges


def _is_page_number(line: str) -> bool:
    return _PAGE_NUMBER.fullmatch(line.strip()) is not None


def _key(line: str) -> str:
    stripped = line.strip()
    if not stripped or len(stripped) > _MAX_LINE_LENGTH:
        return ""
    normalized = _DIGITS.sub("#", stripped.lower())
    return _SPACES.sub(" ", normalized)


def _lines(page: str) -> list[str]:
    return page.replace("\r\n", "\n").replace("\r", "\n").split("\n")
