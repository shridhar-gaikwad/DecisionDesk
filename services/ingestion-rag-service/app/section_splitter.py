"""Splits a page into sections at heading lines, ported from SectionSplitter.java, so each chunk
can carry the title of the section it belongs to and a chunk never mixes two sections. The current
heading carries over to the next page.

A heading is a short line (at most MAX_HEADING_LENGTH chars, no sentence-ending punctuation) that
is either numbered/labelled ("4.", "4.2", "IV.", "B.", "Section 3", "Article 2") and in Title Case,
or written in capitals ("ELIGIBILITY REQUIREMENTS")."""

from dataclasses import dataclass

import regex as re

MAX_HEADING_LENGTH = 90
_MAX_HEADING_WORDS = 12
_NUMBERED = re.compile(
    r"(?:(?:section|article|chapter|part|clause|appendix|schedule|annex)\s+[\w.-]+[.:)]?"
    r"|\d{1,2}(?:\.\d{1,2}){0,3}[.)]?"
    r"|[IVXLC]{1,6}[.)]"
    r"|[A-Z][.)])\s+(.+)",
    re.IGNORECASE,
)
_LETTER = re.compile(r"\p{L}")
_SMALL_WORDS = {
    "a", "an", "and", "as", "at", "by", "for", "from", "in", "into", "of", "on", "or", "the",
    "to", "with", "per", "vs", "via", "&", "-",
}
_STRIP_NON_WORD_EDGES = re.compile(r"^[^\p{L}\d]+|[^\p{L}\d]+$")


@dataclass(frozen=True)
class Section:
    heading: str | None
    text: str


def split(page_text: str, carried: str | None) -> list[Section]:
    """page_text: cleaned page text (lines separated by \\n). carried: heading in force at the
    start of the page (from earlier pages), or None."""
    sections: list[Section] = []
    heading = carried
    body: list[str] = []
    for line in page_text.split("\n"):
        trimmed = line.strip()
        if is_heading(trimmed):
            if "".join(body).strip():
                sections.append(Section(heading, "".join(body)))
            body = []
            heading = trimmed
        body.append(line + "\n")
    if "".join(body).strip():
        sections.append(Section(heading, "".join(body)))
    return sections


def is_heading(line: str) -> bool:
    if not line or len(line) > MAX_HEADING_LENGTH or line.endswith((".", ",", ";")):
        return False
    words = line.split()
    if len(words) > _MAX_HEADING_WORDS or _count_letters(line) < 3:
        return False
    numbered = _NUMBERED.fullmatch(line)
    if numbered is not None:
        group = numbered.group(1)
        return _is_title_case(group) or _is_upper_case(group)
    return len(words) >= 1 and _is_upper_case(line) and _count_letters(line) >= 4


def _is_upper_case(text: str) -> bool:
    any_letter = False
    for char in text:
        if char.isalpha():
            any_letter = True
            if char.islower():
                return False
    return any_letter


def _is_title_case(text: str) -> bool:
    """Most significant words start with a capital: "Eligibility Requirements"."""
    significant = 0
    capitalised = 0
    for word in text.split():
        bare = _STRIP_NON_WORD_EDGES.sub("", word)
        if not bare or bare.lower() in _SMALL_WORDS:
            continue
        significant += 1
        if bare[0].isupper() or bare[0].isdigit():
            capitalised += 1
    return significant > 0 and capitalised * 10 >= significant * 8


def _count_letters(text: str) -> int:
    return len(_LETTER.findall(text))
