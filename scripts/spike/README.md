# Model spike (M0.3)

Two scripts that check the local AI runtimes before any service code depends on them. Each ends with a **SUMMARY** block; paste the blocks back into the M0.4 / M0.5 notes (`docs/spike-notes.md`).

| Script | Runtime | What it checks |
|---|---|---|
| `ollama-spike.sh` | Ollama | Pulls `qwen3:8b` and `nomic-embed-text`. Embeddings: vector size (expect 768), whether vectors are normalised, cosine similarity of a question to a relevant vs an unrelated sentence. Chat: a `QuestionPlan` JSON-schema call with thinking off, temperature 0 and `num_ctx` 8192, run cold and warm: tokens/s, load time, valid JSON, missing keys, facts, decisions, any `<think>` text. Whether each model sits in GPU or CPU memory. |
| `laya-spike.sh` | Laya (`laya-serve`) | Which GET paths answer (health, docs, OpenAPI). The request schema, if OpenAPI is published. Ten `POST /v1/systemone` probes: the documented `choice` shape and variants (`options` as list, `choices`), a low-GPA case that should flip the answer, `noul`, three `score` shapes, two questions in one request, and question-type classification. Latency over 5 calls. |

Everything runs in containers. Nothing is published on host ports: a small `runner` container (bash, curl, jq) reaches Ollama and Laya over the Compose network.

## Prerequisites

- Docker with Compose v2.
- Optional: an NVIDIA GPU with the NVIDIA Container Toolkit. Add `-f compose.gpu.yml` to every command to use it.
- Disk: about 5.5 GB for the Ollama models, plus several GB for the Laya image and its model weights (size not confirmed yet). Models are kept in the named volumes `decisiondesk-ollama-models` and `decisiondesk-laya-models`, so they download once and the main stack (M1.5) can reuse them.

## Run

From this folder (`scripts/spike`), with a GPU:

```bash
docker compose -f compose.yml -f compose.gpu.yml up -d --build ollama laya
docker compose -f compose.yml -f compose.gpu.yml run --rm runner bash ollama-spike.sh
docker compose -f compose.yml -f compose.gpu.yml run --rm runner bash laya-spike.sh
docker compose -f compose.yml logs --tail 80 laya
```

Without a GPU, drop `-f compose.gpu.yml`. The commands are the same in PowerShell.

Paste back:

1. The Ollama SUMMARY block.
2. The Laya SUMMARY block.
3. The last 80 lines of the Laya log (they show `laya-serve --help` and the device it uses).

The blocks are also saved as `out/ollama-summary.txt` and `out/laya-summary.txt`; raw requests and responses are under `out/` (git-ignored). If the Laya summary's `openapi.*` lines look cut short, also send `out/laya/openapi.json`.

Stop everything (the model volumes stay):

```bash
docker compose -f compose.yml -f compose.gpu.yml down
```

## Options

| Setting | How | Default |
|---|---|---|
| Laya checkpoint sent as `model` | `run --rm -e SYSTEM1_MODEL=<name> runner bash laya-spike.sh` | not sent (server default) |
| Extra `laya-serve` options | `LAYA_ARGS=...` in a `.env` file in this folder, then `up -d` again | none |
| Chat model | `run --rm -e CHAT_MODEL=<name> runner bash ollama-spike.sh` | `qwen3:8b` |
| Embedding model | `run --rm -e EMBED_MODEL=<name> runner bash ollama-spike.sh` | `nomic-embed-text` |

## Not confirmed yet

These scripts were written before the runtimes were available, so the spike itself verifies:

- the Laya package and command names (`pip install "laya[serve]"`, `laya-serve`) and whether `laya-serve` accepts `--host` and `--port`; `laya/entrypoint.sh` prints `laya-serve --help` to the log and falls back to plain `laya-serve` when there is no `--host` option;
- the `/v1/systemone` field names for options, levels and model, which the probes are designed to reveal.

If Laya's image fails to build or start, paste the build output or the log instead.
