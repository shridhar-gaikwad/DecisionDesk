"""Unicode normalization and cleanup, ported from DocumentProcessor's normalizeUnicode()/clean()."""

import unicodedata

import regex as re

_ZERO_WIDTH = re.compile(r"[\u00AD\u200B-\u200D\u2060\uFEFF]")
_SINGLE_QUOTES = re.compile(r"[\u2018\u2019\u201A\u201B\u2032]")
_DOUBLE_QUOTES = re.compile(r"[\u201C\u201D\u201E\u201F\u2033]")
_DASHES = re.compile(r"[\u2010\u2011\u2012\u2013\u2014\u2015\u2212]")
_BULLETS = re.compile(
    r"(?m)^\s*[\u2022\u2023\u2043\u2219\u25AA\u25AB\u25CF\u25E6\u25A0\u25A1\u2027\uF0B7\uF0A7]\s*"
)

_HYPHENATED_LINEBREAK = re.compile(r"(\p{L})-\n(\p{Ll})")
# Unicode control chars minus \t (0x09) and \n (0x0A) — Java's [\p{Cntrl}&&[^\n\t]], which the
# `regex` module has no set-intersection syntax for.
_CONTROL_EXCEPT_TAB_NEWLINE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")
_RUNS_OF_SPACES_TABS = re.compile(r"[ \t]+")
_BLANK_LINE_RUNS = re.compile(r"\n{3,}")


def normalize_unicode(text: str) -> str:
    """NFKC folds ligatures/full-width/compatibility chars and non-breaking spaces; typographic
    quotes and dashes become plain ones; bullets become "- "; soft hyphens and zero-width chars
    are removed."""
    text = unicodedata.normalize("NFKC", text)
    text = _ZERO_WIDTH.sub("", text)
    text = _SINGLE_QUOTES.sub("'", text)
    text = _DOUBLE_QUOTES.sub('"', text)
    text = _DASHES.sub("-", text)
    text = _BULLETS.sub("- ", text)
    return text


def clean(raw: str) -> str:
    """Joins words hyphenated across lines, drops control characters, keeps paragraph breaks."""
    text = raw.replace("\r", "")
    text = _HYPHENATED_LINEBREAK.sub(r"\1\2", text)
    text = _CONTROL_EXCEPT_TAB_NEWLINE.sub("", text)
    text = _RUNS_OF_SPACES_TABS.sub(" ", text)
    text = _BLANK_LINE_RUNS.sub("\n\n", text)
    return text.strip()
