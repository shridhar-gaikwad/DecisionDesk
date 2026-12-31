import asyncio
import logging
from contextlib import asynccontextmanager

import asyncpg
import httpx
from fastapi import FastAPI, status
from fastapi.responses import JSONResponse

from app import db_bootstrap
from app.chunker import TextChunker
from app.config import Settings
from app.documents_client import DocumentsClient
from app.embeddings import EmbeddingClient
from app.models import ChunkHitResponse, IngestRequest, RetrievalRequest, RetrievalResponse
from app.pipeline import IngestionPipeline
from app.retrieval_service import RetrievalService
from app.storage import Storage

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

settings = Settings()


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.pool = await asyncpg.create_pool(settings.database_url)
    await db_bootstrap.apply(app.state.pool)
    app.state.http = httpx.AsyncClient(timeout=httpx.Timeout(30.0))
    app.state.storage = Storage(settings.storage_dir)
    app.state.chunker = TextChunker(settings.chunk_size_tokens, settings.chunk_overlap_tokens)
    app.state.embedding_client = EmbeddingClient(
        app.state.http, settings.ollama_base_url, settings.ollama_embedding_model, settings.embedding_dimensions
    )
    app.state.documents_client = DocumentsClient(app.state.http, settings.documents_service_url)
    app.state.pipeline = IngestionPipeline(
        settings, app.state.pool, app.state.storage, app.state.chunker,
        app.state.embedding_client, app.state.documents_client,
    )
    app.state.retrieval_service = RetrievalService(settings, app.state.pool, app.state.embedding_client)
    # Bounded: at most pdf_processing_concurrency documents at once, the rest queue
    # (CPU-only Ollama is slow) — mirrors DocumentProcessor's fixed thread pool.
    app.state.semaphore = asyncio.Semaphore(settings.pdf_processing_concurrency)
    try:
        yield
    finally:
        await app.state.http.aclose()
        await app.state.pool.close()


app = FastAPI(title="Ingestion & RAG Service", lifespan=lifespan)


@app.get("/health")
async def health():
    return {"status": "UP"}


@app.post("/internal/ingest", status_code=status.HTTP_202_ACCEPTED)
async def ingest(request: IngestRequest):
    """Service-to-service only (not routed through the Gateway): Documents Service hands off a
    stored PDF here and gets 202 immediately; processing happens in the background and reports
    back via POST {documentsServiceUrl}/internal/documents/{id}/status."""
    asyncio.create_task(_process_bounded(request))
    return {"accepted": True}


async def _process_bounded(request: IngestRequest) -> None:
    async with app.state.semaphore:
        await app.state.pipeline.process(
            request.document_id, request.organization_id, request.storage_path, request.original_filename
        )


@app.post("/internal/retrieve", response_model=RetrievalResponse, response_model_by_alias=True)
async def retrieve(request: RetrievalRequest):
    """Service-to-service only: Assistant Service calls this once per question. Returns the fused
    hybrid-search chunks, or an empty list (with the best similarity it still saw) when nothing
    clears the similarity floor — the caller should then answer "not in the knowledge base"
    without calling the LLM, same as the monolith's retrieval guard."""
    result = await app.state.retrieval_service.retrieve(request.organization_id, request.question)
    return RetrievalResponse(
        chunks=[
            ChunkHitResponse(
                chunk_id=hit.chunk_id,
                document_id=hit.document_id,
                page_number=hit.page_number,
                chunk_index=hit.chunk_index,
                content=hit.content,
                similarity=hit.similarity,
                vector_rank=hit.vector_rank,
                text_rank=hit.text_rank,
                rrf_score=hit.rrf_score,
            )
            for hit in result.chunks
        ],
        best_similarity=result.best_similarity,
    )


@app.exception_handler(Exception)
async def unhandled_exception_handler(_request, exc: Exception):
    logger.exception("Unhandled error", exc_info=exc)
    return JSONResponse(status_code=500, content={"title": "Internal error", "status": 500})
