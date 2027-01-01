"""Stable error codes for /api/ask, ported from the subset of ErrorCode.java this service needs.
Returned as RFC 9457 problem+json, matching the monolith's and the other Java services' contract."""

from enum import Enum

_TYPE_BASE = "https://decisiondesk.local/errors/"


class ErrorCode(Enum):
    VALIDATION_FAILED = (400, "Invalid request")
    ASSISTANT_TOKEN_INVALID = (401, "Invalid assistant link")
    QUESTION_EMPTY = (400, "Empty question")
    QUESTION_TOO_LONG = (400, "Question too long")
    LLM_UNAVAILABLE = (503, "Assistant temporarily unavailable")
    RATE_LIMITED = (429, "Too many requests")
    NOT_FOUND = (404, "Not found")
    INTERNAL_ERROR = (500, "Unexpected error")

    def __init__(self, status: int, title: str):
        self.status = status
        self.title = title

    @property
    def type(self) -> str:
        return _TYPE_BASE + self.name.lower().replace("_", "-")


class ApiError(Exception):
    """An expected error with a stable code and a message that is safe to show to the visitor."""

    def __init__(self, code: ErrorCode, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


class RateLimitedException(ApiError):
    """429 with a Retry-After header (seconds until the caller may try again)."""

    def __init__(self, message: str, retry_after_seconds: int):
        super().__init__(ErrorCode.RATE_LIMITED, message)
        self.retry_after_seconds = retry_after_seconds
