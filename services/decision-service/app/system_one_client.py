"""HTTP adapter for System 1 (Laya, POST /v1/systemone), ported from SystemOneClient.java. One
question per request, so a slow or failed decision never holds up the others. Booleans go on the
wire as a 2-option choice {YES, NO}. The response is read leniently (answers keyed by question,
with a probability map or an answer + confidence), because the exact laya-serve response shape is
confirmed only in the spike."""

import logging

import httpx

logger = logging.getLogger(__name__)

_ANSWER_CONTAINERS = ("answers", "results", "questions", "outputs")
_PROBABILITY_FIELDS = ("probabilities", "distribution", "probs", "scores", "options")
_ANSWER_FIELDS = ("answer", "choice", "label", "value")
_CONFIDENCE_FIELDS = ("confidence", "probability", "p")


class SystemOneError(RuntimeError):
    pass


class SystemOneClient:
    def __init__(
        self,
        http: httpx.AsyncClient,
        base_url: str,
        model: str,
        max_retries: int,
        connect_timeout: float,
        read_timeout: float,
    ):
        self._http = http
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._max_retries = max_retries
        self._timeout = httpx.Timeout(read_timeout, connect=connect_timeout)

    async def choose(
        self, key: str, instructions: str, options: dict[str, str], state: dict[str, object]
    ) -> dict[str, float]:
        """options: option key -> probability, normalized to sum 1. Raises SystemOneError after
        the retries fail or the reply cannot be read."""
        question = {"type": "choice", "instructions": instructions, "criteria": options}
        body: dict[str, object] = {}
        if self._model:
            body["model"] = self._model
        body["state"] = state
        body["questions"] = {key: question}

        last_error: Exception | None = None
        for attempt in range(self._max_retries + 1):
            try:
                response = await self._http.post(
                    f"{self._base_url}/v1/systemone", json=body, timeout=self._timeout
                )
                response.raise_for_status()
                return _distribution(response.json() or {}, key, options)
            except (httpx.HTTPError, SystemOneError, ValueError) as exc:
                last_error = exc
                logger.debug("System 1 call failed (attempt %s): key=%s", attempt + 1, key, exc_info=exc)
        raise SystemOneError(f"System 1 unavailable: {last_error}") from last_error


def _distribution(root: dict, key: str, options: dict[str, str]) -> dict[str, float]:
    """Finds this question's answer in the reply and turns it into a probability per option."""
    node = None
    for container in _ANSWER_CONTAINERS:
        c = root.get(container)
        if isinstance(c, dict) and key in c:
            node = c[key]
            break
    if node is None:
        node = root.get(key, root)
    if not isinstance(node, dict):
        raise SystemOneError(f"System 1 reply has no answer for {key}")

    for field in _PROBABILITY_FIELDS:
        prob_map = node.get(field)
        if isinstance(prob_map, dict):
            probabilities: dict[str, float] = {}
            for raw_key, raw_value in prob_map.items():
                option = _match(raw_key, options)
                if option is not None and isinstance(raw_value, (int, float)) and not isinstance(raw_value, bool):
                    probabilities[option] = probabilities.get(option, 0.0) + float(raw_value)
            if probabilities:
                return _normalize(probabilities, options)

    for field in _ANSWER_FIELDS:
        answer = node.get(field)
        if isinstance(answer, str):
            option = _match(answer, options)
            if option is not None:
                confidence = 1.0
                for c_field in _CONFIDENCE_FIELDS:
                    value = node.get(c_field)
                    if isinstance(value, (int, float)) and not isinstance(value, bool):
                        confidence = float(value)
                probabilities = {option: confidence}
                rest = (1.0 - confidence) / max(1, len(options) - 1)
                for o in options:
                    probabilities.setdefault(o, rest)
                return _normalize(probabilities, options)

    raise SystemOneError(f"System 1 reply has no answer for {key}")


def _match(raw: str, options: dict[str, str]) -> str | None:
    wanted = raw.strip()
    for option in options:
        if option.lower() == wanted.lower():
            return option
    return None


def _normalize(raw: dict[str, float], options: dict[str, str]) -> dict[str, float]:
    total = sum(max(0.0, v) for v in raw.values())
    result: dict[str, float] = {}
    for option in options:
        p = max(0.0, raw.get(option, 0.0))
        result[option] = (p / total) if total > 0 else (1.0 / len(options))
    return result
