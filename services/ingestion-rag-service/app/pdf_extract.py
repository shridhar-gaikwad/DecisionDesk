"""Per-page text extraction, ported from DocumentProcessor.extractPages(). Header/footer removal
runs on the raw per-page text before per-page cleaning, mirroring the Java pipeline's order."""

import io
from dataclasses import dataclass

from pypdf import PdfReader

from app import header_footer, text_clean


@dataclass(frozen=True)
class Page:
    number: int
    text: str


@dataclass(frozen=True)
class Extracted:
    pages: list[Page]
    header_footer_lines: list[header_footer.KeptLine]


def extract_pages(pdf_bytes: bytes) -> Extracted:
    reader = PdfReader(io.BytesIO(pdf_bytes))
    raw = [text_clean.normalize_unicode(page.extract_text() or "") for page in reader.pages]
    removed = header_footer.remove(raw)
    pages = [Page(i + 1, text_clean.clean(page_text)) for i, page_text in enumerate(removed.pages)]
    return Extracted(pages, removed.header_footer_lines)
