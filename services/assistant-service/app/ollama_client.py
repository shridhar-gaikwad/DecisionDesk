"""Thin wrapper over Ollama's native POST /api/chat. This service has no Spring AI equivalent in
Python, so it talks to the same Ollama instance directly instead of through an abstraction layer.
think/keep_alive mirror application.yml's spring.ai.ollama.chat.* defaults (no hidden reasoning:
faster, clean JSON, nothing private to leak)."""

import httpx


class OllamaChatClient:
    def __init__(self, http: httpx.AsyncClient, base_url: str, model: str, num_ctx: int):
        self._http = http
        self._base_url = base_url.rstrip("/")
        self._model = model
        self._num_ctx = num_ctx

    async def chat(self, system_prompt: str, messages: list[dict[str, str]], temperature: float) -> str:
        payload = {
            "model": self._model,
            "messages": [{"role": "system", "content": system_prompt}, *messages],
            "stream": False,
            "think": False,
            "keep_alive": "30m",
            "options": {"temperature": temperature, "num_ctx": self._num_ctx},
        }
        response = await self._http.post(f"{self._base_url}/api/chat", json=payload)
        response.raise_for_status()
        body = response.json()
        return body["message"]["content"]
