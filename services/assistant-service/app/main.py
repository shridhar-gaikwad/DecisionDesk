import logging
from contextlib import asynccontextmanager

import httpx
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from app.answer_generator import AnswerGenerator
from app.ask_rate_limiter import AskRateLimiter
from app.ask_service import AskService
from app.config import Settings
from app.decision_client import DecisionClient
from app.decision_pipeline import DecisionPipeline
from app.documents_client import DocumentsClient
from app.errors import ApiError, ErrorCode, RateLimitedException
from app.ingestion_client import IngestionClient
from app.models import AskRequest, AskResponse
from app.ollama_client import OllamaChatClient
from app.question_log_client import QuestionLogClient
from app.question_planner import QuestionPlanner

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

settings = Settings()


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.http = httpx.AsyncClient(
        timeout=httpx.Timeout(settings.ollama_read_timeout_seconds, connect=settings.ollama_connect_timeout_seconds)
    )
    chat = OllamaChatClient(
        app.state.http, settings.ollama_base_url, settings.ollama_chat_model, settings.ollama_num_ctx
    )
    documents = DocumentsClient(app.state.http, settings.documents_service_url)
    ingestion = IngestionClient(app.state.http, settings.ingestion_service_url)
    decisions = DecisionClient(app.state.http, settings.decision_service_url)
    question_log = QuestionLogClient(app.state.http, settings.audit_service_url)
    generator = AnswerGenerator(chat, settings.answer_temperature)
    planner = QuestionPlanner(chat, settings.plan_temperature, settings.max_decisions)
    pipeline = DecisionPipeline(planner, decisions, documents, generator, settings.decision_pipeline_enabled)
    app.state.ask_service = AskService(documents, ingestion, generator, pipeline, question_log)
    app.state.rate_limiter = AskRateLimiter(settings.ask_per_ip_per_minute, settings.ask_per_token_per_minute)
    try:
        yield
    finally:
        await app.state.http.aclose()


app = FastAPI(title="Assistant Service", lifespan=lifespan)


def _problem(code: ErrorCode, detail: str) -> dict:
    return {"type": code.type, "title": code.title, "status": code.status, "detail": detail, "code": code.name}


@app.exception_handler(RateLimitedException)
async def handle_rate_limited(_request: Request, exc: RateLimitedException):
    return JSONResponse(
        status_code=exc.code.status,
        content=_problem(exc.code, exc.message),
        headers={"Retry-After": str(exc.retry_after_seconds)},
    )


@app.exception_handler(ApiError)
async def handle_api_error(_request: Request, exc: ApiError):
    return JSONResponse(status_code=exc.code.status, content=_problem(exc.code, exc.message))


@app.exception_handler(RequestValidationError)
async def handle_validation_error(_request: Request, _exc: RequestValidationError):
    return JSONResponse(status_code=400, content=_problem(ErrorCode.VALIDATION_FAILED, "One or more fields are invalid."))


@app.exception_handler(Exception)
async def handle_unexpected(_request: Request, exc: Exception):
    logger.exception("Unhandled error", exc_info=exc)
    return JSONResponse(
        status_code=500, content=_problem(ErrorCode.INTERNAL_ERROR, "Something went wrong. Please try again.")
    )


@app.get("/health")
async def health():
    return {"status": "UP"}


@app.post("/api/ask")
async def ask(payload: AskRequest, request: Request):
    """Visitor question endpoint (no login): the assistant token in the body is the only
    credential. Rate-limited per client IP and per token before any lookup or model call."""
    app.state.rate_limiter.check(request.client.host if request.client else None, payload.assistant_token)
    result = await app.state.ask_service.ask(payload.assistant_token, payload.question, payload.session_id)
    trace = result.trace if payload.include_trace else None
    response = AskResponse(answer=result.answer, outcome=result.outcome, references=result.references, trace=trace)
    return JSONResponse(content=response.model_dump(mode="json", by_alias=True, exclude_none=True))
