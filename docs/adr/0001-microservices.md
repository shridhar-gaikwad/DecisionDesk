# ADR-0001: Lean microservices behind one gateway

- **Status:** Superseded by [ADR-0007](0007-single-module-app.md)
- **Date:** 2026-12-03
- **Label:** [C] Constraint (microservices); service boundaries [R]
- **Plan reference:** §3 D1, D2; §5

## Context

The project brief requires microservices [C]. The assignment leaves technology open [E §14] and allows 2–3 days [E §15]. Microservices cost time: wiring, Docker networking, auth between services, and more to debug. The grading weights AI architecture and decision-making highest (55%), so the boundaries should make the LLM / System 1 / application-logic split visible.

## Decision

Build **four domain services and a gateway**, each owning one data set or one AI capability:

| Service | Owns |
|---|---|
| `api-gateway` | Routing, JWT pre-check, rate limit, CORS, single public origin |
| `identity-service` | Organizations, admin users, JWT issue |
| `knowledge-service` | Documents, chunks, embeddings, retrieval |
| `assistant-service` | Assistant token, `/api/ask` orchestration, LLM calls, combiner, usage |
| `decision-service` | System 1 boundary: typed decisions, parallel fan-out, normalisation |

Synchronous REST between services; no service discovery or config server; a thin shared `common` module.

## Alternatives considered

| Option | Why not |
|---|---|
| Monolith | Violates the constraint; hides the AI boundaries graders look for |
| Modular monolith (Spring Modulith) | Best fit for 2–3 days, but violates the constraint. Kept as the **fallback** |
| Fine-grained services (6+, e.g. a separate LLM service, upload service) | More wiring for no benefit; Spring AI already abstracts the LLM |

## Consequences

- **Positive:** clear ownership; `decision-service` makes the System 1 boundary explicit; services scale independently.
- **Negative:** five deployables in three days; distributed debugging; internal auth needed (`X-Internal-Key`); synchronous coupling from assistant to knowledge and decision.
- **Mitigations:** shared `common` (ProblemDetail, TenantContext, JWT utils, internal-key filter); one Postgres; one Compose file; Compose DNS instead of Eureka.
- **Fallback:** if day 1 slips, collapse into one Spring Modulith app with the same packages. Keep `common` thin and keep cross-service calls behind ports so the switch is mechanical.
