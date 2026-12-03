# ADR-0006: No message broker in the MVP

- **Status:** Accepted
- **Date:** 2026-12-03
- **Label:** [C] Constraint (no Kafka, Eureka or Config Server); in-process async [R]
- **Plan reference:** §3 D15–D17; §4 "considered and rejected"

## Context

PDF processing (extract, chunk, embed) takes seconds to minutes with local embeddings, so uploads must not block. The brief has no event-driven requirement. Every extra container costs setup and debugging time in a 2–3 day window.

## Decision

- **No Kafka or RabbitMQ.** Ingestion runs asynchronously **inside `knowledge-service`**: the upload returns `202`, a task on a virtual thread (`@Async` with a virtual-thread executor) processes the file, and progress lives in `document.status` (`PROCESSING` → `READY` / `FAILED`), which the dashboard polls.
- Service-to-service calls are **synchronous REST** (`RestClient` + HTTP interface clients).
- **No service discovery or config server:** Compose DNS and env vars are enough.

## Alternatives considered

| Option | Why not |
|---|---|
| Kafka | Heavy for one producer and one consumer; adds a container and failure modes |
| RabbitMQ | Lighter, but still no requirement for it |
| Synchronous ingestion | Request would hang for the whole embedding run |

## Consequences

- **Positive:** fewer moving parts; simple debugging; status is visible and retryable via `POST /api/documents/{id}/reprocess`.
- **Negative:** a crash during processing leaves a document in `PROCESSING`; work is not distributed across replicas.
- **Mitigations:** on startup, mark documents stuck in `PROCESSING` longer than a timeout as `FAILED` so they can be reprocessed [R].
- **Production path (README):** event-driven ingestion (`DocumentUploaded` → worker) with a transactional outbox.
