"""In-memory token buckets keyed by a string (an IP, a token hash), ported from RateLimiter.java.
Each bucket holds `capacity` requests and refills continuously at `capacity` per minute, so short
bursts are allowed and the average is capped. Single-instance only (state is per process); idle
buckets are dropped to bound memory."""

import hashlib
import math
import threading
import time

_CLEANUP_THRESHOLD = 10_000
_IDLE_SECONDS = 600.0


class RateLimiter:
    def __init__(self, requests_per_minute: int):
        self._capacity = requests_per_minute
        self._refill_per_second = requests_per_minute / 60.0
        self._buckets: dict[str, "_Bucket"] = {}
        self._lock = threading.Lock()

    def try_acquire(self, key: str) -> int:
        """Returns 0 if allowed (and counted), otherwise the seconds to wait before retrying."""
        now = time.monotonic()
        with self._lock:
            if len(self._buckets) > _CLEANUP_THRESHOLD:
                self._buckets = {
                    k: b for k, b in self._buckets.items() if now - b.updated_at <= _IDLE_SECONDS
                }
            bucket = self._buckets.setdefault(key, _Bucket(self._capacity, now))
        return bucket.take(now, self._capacity, self._refill_per_second)


class _Bucket:
    def __init__(self, capacity: int, now: float):
        self.tokens = float(capacity)
        self.updated_at = now
        self._lock = threading.Lock()

    def take(self, now: float, capacity: int, refill_per_second: float) -> int:
        with self._lock:
            self.tokens = min(capacity, self.tokens + (now - self.updated_at) * refill_per_second)
            self.updated_at = now
            if self.tokens >= 1:
                self.tokens -= 1
                return 0
            missing_seconds = (1 - self.tokens) / refill_per_second
            return max(1, math.ceil(missing_seconds))


def hash_token(token: str) -> str:
    """Local rate-limit bucket key only; not compared against any stored value, so it need not
    match the crypto Documents Service uses for the token's own lookup hash."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()
