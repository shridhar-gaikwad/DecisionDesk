"""Background pipeline that turns a stored PDF into the knowledge base, ported from
DocumentProcessor.java: per-page text -> clean -> chunks (never across pages) -> embeddings
(nomic-embed-text, search_document prefix) -> document_chunk rows with page numbers, vectors and
full-text. Chunks and the status report to Documents Service are written only once extraction and
embedding both succeed, so a document is reported READY only when it is actually searchable."""

import logging
from dataclasses import dataclass
from uuid import UUID

import asyncpg
import httpx

from app import chunk_repository, header_footer, pdf_extract, section_splitter
from app.chunker import TextChunker, estimate_tokens
from app.config import Settings
from app.documents_client import DocumentsClient
from app.embeddings import EmbeddingClient
from app.models import DocumentStatus
from app.storage import Storage

logger = logging.getLogger(__name__)

PDF_NO_TEXT = "PDF_NO_TEXT"
PROCESSING_FAILED = "DOCUMENT_PROCESSING_FAILED"
_MIN_TEXT_CHARS = 20
_HEADER_FOOTER_MAX_CHARS = 2000


@dataclass(frozen=True)
class _PendingChunk:
    page: int
    index: int
    content: str


class IngestionPipeline:
    def __init__(
        self,
        settings: Settings,
        pool: asyncpg.Pool,
        storage: Storage,
        chunker: TextChunker,
        embedding_client: EmbeddingClient,
        documents_client: DocumentsClient,
    ):
        self._settings = settings
        self._pool = pool
        self._storage = storage
        self._chunker = chunker
        self._embedding_client = embedding_client
        self._documents_client = documents_client

    async def process(self, document_id: UUID, organization_id: UUID, storage_path: str, original_filename: str) -> None:
        try:
            pdf_bytes = self._storage.read(storage_path)
            extracted = pdf_extract.extract_pages(pdf_bytes)
            text_chars = sum(len(page.text) for page in extracted.pages)
            if text_chars < _MIN_TEXT_CHARS:
                await self._fail(document_id, organization_id, PDF_NO_TEXT)
                return

            pending = self._chunk_pages(extracted.pages)
            self._add_header_footer_chunk(pending, extracted.header_footer_lines)
            chunks = await self._embed(original_filename, pending)

            async with self._pool.acquire() as conn:
                async with conn.transaction():
                    await chunk_repository.delete_by_document(conn, organization_id, document_id)
                    await chunk_repository.insert_all(
                        conn, organization_id, document_id, self._settings.ollama_embedding_model, chunks
                    )

            await self._documents_client.report_status(document_id, DocumentStatus.READY, chunk_count=len(chunks))
            logger.info(
                "Document ready: orgId=%s, documentId=%s, pages=%s, chunks=%s",
                organization_id, document_id, len(extracted.pages), len(chunks),
            )
        except (OSError, httpx.HTTPError, ValueError, asyncpg.PostgresError) as exc:
            logger.warning("Document processing failed: orgId=%s, documentId=%s", organization_id, document_id, exc_info=exc)
            await self._fail(document_id, organization_id, PROCESSING_FAILED)

    def _chunk_pages(self, pages: list[pdf_extract.Page]) -> list[_PendingChunk]:
        """Page by page, section by section: a chunk never spans two pages or two sections. A chunk
        that does not start with its section heading gets "Section: …" in front."""
        result: list[_PendingChunk] = []
        index = 0
        heading: str | None = None
        for page in pages:
            for section in section_splitter.split(page.text, heading):
                heading = section.heading
                for content in self._chunker.chunk(section.text):
                    result.append(_PendingChunk(page.number, index, _with_heading(section.heading, content)))
                    index += 1
        return result

    @staticmethod
    def _add_header_footer_chunk(pending: list[_PendingChunk], lines: list[header_footer.KeptLine]) -> None:
        """Header/footer text can matter (policy name, version, effective date, department). It is
        kept once as its own searchable chunk, cited at the first page it appeared on."""
        if not lines:
            return
        text = "Header and footer text repeated on the pages of this document: " + " | ".join(
            line.text for line in lines
        )
        content = text[:_HEADER_FOOTER_MAX_CHARS]
        pending.append(_PendingChunk(lines[0].first_page, len(pending), content))

    async def _embed(self, filename: str, pending: list[_PendingChunk]) -> list[chunk_repository.NewChunk]:
        prefix = self._settings.embedding_document_prefix
        batch_size = self._settings.embedding_batch_size
        result: list[chunk_repository.NewChunk] = []
        for start in range(0, len(pending), batch_size):
            batch = pending[start : start + batch_size]
            texts = [f"{prefix}{filename} — p.{chunk.page}: {chunk.content}" for chunk in batch]
            vectors = await self._embedding_client.embed_batch(texts)
            for chunk, vector in zip(batch, vectors):
                result.append(
                    chunk_repository.NewChunk(chunk.page, chunk.index, chunk.content, estimate_tokens(chunk.content), vector)
                )
        return result

    async def _fail(self, document_id: UUID, organization_id: UUID, code: str) -> None:
        async with self._pool.acquire() as conn:
            async with conn.transaction():
                await chunk_repository.delete_by_document(conn, organization_id, document_id)
        await self._documents_client.report_status(document_id, DocumentStatus.FAILED, error_code=code)


def _with_heading(heading: str | None, content: str) -> str:
    if heading is None or content.startswith(heading):
        return content
    return f"Section: {heading}\n{content}"
