"""Limits POST /api/ask: per visitor IP, so one visitor cannot flood an assistant, and per
assistant token, so a leaked embed cannot drain the organization's model capacity. Checked before
any Documents Service lookup or model call. Ported from AskRateLimiter.java."""

from app.errors import RateLimitedException
from app.rate_limiter import RateLimiter, hash_token


class AskRateLimiter:
    def __init__(self, per_ip_per_minute: int, per_token_per_minute: int):
        self._per_ip = RateLimiter(per_ip_per_minute)
        self._per_token = RateLimiter(per_token_per_minute)

    def check(self, client_ip: str | None, token: str | None) -> None:
        wait = self._per_ip.try_acquire(client_ip or "unknown")
        if wait > 0:
            raise RateLimitedException(
                f"You're asking questions too quickly. Please wait {wait} seconds and try again.", wait
            )
        wait = self._per_token.try_acquire(hash_token(token or ""))
        if wait > 0:
            raise RateLimitedException(
                f"This assistant is receiving too many questions right now. Please try again in "
                f"{wait} seconds.",
                wait,
            )
