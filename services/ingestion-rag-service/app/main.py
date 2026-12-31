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
from app.models import IngestRequest
from app.pipeline import IngestionPipeline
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


@app.exception_handler(Exception)
async def unhandled_exception_handler(_request, exc: Exception):
    logger.exception("Unhandled error", exc_info=exc)
    return JSONResponse(status_code=500, content={"title": "Internal error", "status": 500})
