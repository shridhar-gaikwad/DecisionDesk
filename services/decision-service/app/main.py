import logging
import time
from contextlib import asynccontextmanager

import httpx
from fastapi import FastAPI
from fastapi.responses import JSONResponse

from app import combination_engine, expr as expr_mod, verdict as verdict_mod
from app.config import Settings
from app.decision_result import DecisionResult
from app.decision_service import DecisionService
from app.models import ChunkSourceResponse, DecideRequest, DecideResponse, DecisionResultResponse
from app.retrieval_client import RetrievalClient
from app.system_one_client import SystemOneClient

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

settings = Settings()


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.http = httpx.AsyncClient(timeout=httpx.Timeout(30.0))
    app.state.retrieval_client = RetrievalClient(app.state.http, settings.ingestion_service_url)
    app.state.system_one_client = SystemOneClient(
        app.state.http, settings.system1_base_url, settings.system1_model, settings.system1_max_retries,
        settings.system1_connect_timeout_seconds, settings.system1_read_timeout_seconds,
    )
    app.state.decision_service = DecisionService(settings, app.state.retrieval_client, app.state.system_one_client)
    try:
        yield
    finally:
        await app.state.http.aclose()


app = FastAPI(title="Decision Service", lifespan=lifespan)


@app.get("/health")
async def health():
    return {"status": "UP"}


@app.post("/internal/decide", response_model=DecideResponse, response_model_by_alias=True)
async def decide(request: DecideRequest):
    """Service-to-service only: Assistant Service calls this once per decision question, after its
    own LLM "understand" step has produced and validated a plan. This service never calls an LLM:
    only System 1 (Laya) and the deterministic rule adapter decide; combination and the verdict
    mapping are pure code."""
    stage_ms: dict[str, int] = {}

    combine = expr_mod.parse(request.combine)

    started = time.monotonic()
    results = await app.state.decision_service.decide(request.organization_id, request)
    stage_ms["retrieveAndDecide"] = round((time.monotonic() - started) * 1000)

    by_key: dict[str, DecisionResult] = {r.key: r for r in results}
    combined = combination_engine.evaluate(combine, by_key)
    verdict = verdict_mod.verdict(combine, combined, by_key)

    return DecideResponse(
        decisions=[
            DecisionResultResponse(
                key=r.key, type=r.type, status=r.status.value, value=r.value, confidence=r.confidence,
                adapter=r.adapter, detail=r.detail,
                sources=[
                    ChunkSourceResponse(
                        chunk_id=s.chunk_id, document_id=s.document_id, page_number=s.page_number,
                        content=s.content, similarity=s.similarity,
                    )
                    for s in r.sources
                ],
            )
            for r in results
        ],
        verdict=verdict.value,
        # because is a set in the combiner (order doesn't affect correctness); sorted for a
        # deterministic response instead of replicating Java's LinkedHashSet insertion order.
        because=sorted(combined.because),
        stage_ms=stage_ms,
    )


@app.exception_handler(Exception)
async def unhandled_exception_handler(_request, exc: Exception):
    logger.exception("Unhandled error", exc_info=exc)
    return JSONResponse(status_code=500, content={"title": "Internal error", "status": 500})
