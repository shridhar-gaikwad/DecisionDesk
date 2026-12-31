"""Splits one page's text into overlapping chunks (~500 tokens, ~80 overlap), ported from
TextChunker.java. Works page by page, so a chunk never spans two pages and its page number is
exact for citations. Splits on paragraph, then sentence boundaries; only an overlong sentence is
cut at a word boundary."""

import re

CHARS_PER_TOKEN = 4  # rough English average; good enough for sizing chunks without a tokenizer

_PARAGRAPH_BREAK = re.compile(r"\n\s*\n")
_WHITESPACE_RUN = re.compile(r"\s+")
_SENTENCE_BOUNDARY = re.compile(r"(?<=[.!?;:])\s+")


class TextChunker:
    def __init__(self, chunk_size_tokens: int, chunk_overlap_tokens: int):
        self._max_chars = chunk_size_tokens * CHARS_PER_TOKEN
        self._overlap_chars = chunk_overlap_tokens * CHARS_PER_TOKEN

    def chunk(self, page_text: str) -> list[str]:
        sentences = self._sentences(page_text)
        chunks: list[str] = []
        current: list[str] = []
        current_length = 0
        new_sentences = 0  # sentences added since the last chunk (the rest is carried-over overlap)

        for sentence in sentences:
            if current_length > 0 and current_length + 1 + len(sentence) > self._max_chars:
                if new_sentences > 0:
                    chunks.append(" ".join(current))
                    current = self._overlap_tail(current)
                else:
                    current = []  # overlap alone would not fit with this sentence
                current_length = self._joined_length(current)
                new_sentences = 0
            current.append(sentence)
            current_length += (1 if current_length > 0 else 0) + len(sentence)
            new_sentences += 1
        if new_sentences > 0:
            chunks.append(" ".join(current))
        return chunks

    def _overlap_tail(self, previous: list[str]) -> list[str]:
        """Trailing sentences of the previous chunk, up to the overlap size, to keep context
        across chunks."""
        tail: list[str] = []
        length = 0
        for sentence in reversed(previous):
            if length + len(sentence) > self._overlap_chars:
                break
            tail.insert(0, sentence)
            length += len(sentence) + 1
        return tail

    def _sentences(self, text: str) -> list[str]:
        result: list[str] = []
        for paragraph in _PARAGRAPH_BREAK.split(text):
            cleaned = _WHITESPACE_RUN.sub(" ", paragraph).strip()
            if not cleaned:
                continue
            for sentence in _SENTENCE_BOUNDARY.split(cleaned):
                if not sentence.strip():
                    continue
                if len(sentence) <= self._max_chars:
                    result.append(sentence)
                else:
                    result.extend(self._hard_split(sentence))
        return result

    def _hard_split(self, sentence: str) -> list[str]:
        parts: list[str] = []
        start = 0
        n = len(sentence)
        while start < n:
            end = min(n, start + self._max_chars)
            if end < n:
                space = sentence.rfind(" ", start, end)
                if space > start:
                    end = space
            parts.append(sentence[start:end].strip())
            start = end
        return parts

    @staticmethod
    def _joined_length(parts: list[str]) -> int:
        return 0 if not parts else len(" ".join(parts))


def estimate_tokens(text: str) -> int:
    return max(1, (len(text) + CHARS_PER_TOKEN - 1) // CHARS_PER_TOKEN)
