# ADR-0005: Free local models on Ollama (qwen3:8b, nomic-embed-text)

- **Status:** Accepted
- **Date:** 2026-12-03
- **Label:** [C] Constraint
- **Plan reference:** §3 D10, D13; §4. **Supersedes** the plan's OpenAI choice (chat + `text-embedding-3-small`, 1536 dims)

## Context

The pipeline needs a chat model (understand/decompose, write the grounded answer) and an embedding model. The original plan chose OpenAI for both. The project now requires free, local models: no API keys, no cost, no document text leaving the host.

## Decision

- Run **Ollama** in Docker Compose.
- Chat: **`qwen3:8b`** via Spring AI `ChatClient`, JSON-schema structured output (`.entity(…)`), thinking off, temperature 0 (plan) / 0.2 (answer), `num_ctx` 8192.
- Embeddings: **`nomic-embed-text`**, **768 dimensions** → `vector(768)`, with task prefixes `search_document: ` / `search_query: `.
- Both behind ports (`LanguageModelPort`, `EmbeddingPort`), so another Spring AI provider can be swapped in by config.

## Alternatives considered

| Option | Why not |
|---|---|
| OpenAI (plan's original choice) | Paid API key; document text sent to a third party |
| Anthropic / other hosted APIs | Same |
| Larger local models (e.g. 14B+) | Too much RAM/VRAM for a typical laptop |
| Smaller local models (≤ 4B) | Less reliable JSON plans |

## Consequences

- **Positive:** no cost or keys; one-command local run; full privacy; reproducible demos.
- **Negative:** needs ~16 GB RAM and ~6 GB of model downloads; slower than hosted APIs (GPU strongly recommended); an 8B model produces malformed or bundled plans more often.
- **Mitigations:** strict JSON schema + Java plan validator + one retry + fallback to plain RAG; few-shot prompts; strip `<think>` blocks; macOS runs Ollama natively for GPU access.
- **Follow-ups:** the plan's 0.30 similarity floor was tuned for OpenAI embeddings; recalibrate it for `nomic-embed-text` on Q1–Q12. Changing the embedding model later requires re-embedding all chunks.
