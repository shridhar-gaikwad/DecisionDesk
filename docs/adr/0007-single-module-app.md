# ADR-0007: Collapse to a single Spring Boot module

- **Status:** Accepted
- **Date:** 2026-12-06
- **Label:** [C] Constraint (exercises the fallback [ADR-0001](0001-microservices.md) reserved); package boundaries [R]
- **Supersedes:** [ADR-0001](0001-microservices.md)'s service split (the Modulith fallback it names is what this ADR records taking)

## Context

ADR-0001 chose four domain services behind a gateway, explicitly because the brief's time box (2–3 days) made that
risky, and named a fallback for exactly this: "if day 1 slips, collapse into one Spring Modulith app with the same
packages." That is what happened: building five deployables (gateway, identity, knowledge, assistant, decision),
their Docker networking, an internal-auth header between them, and five Flyway histories would have cost time the
AI architecture and decision-making work needed instead — and that work is what the brief weights highest (55%).

## Decision

One Spring Boot application, one Maven module, package-per-concern instead of service-per-deployable:

| Package | Was | Now owns |
|---|---|---|
| `com.decisiondesk.identity` | `identity-service` | Organization registration, admin login, JWT issue |
| `com.decisiondesk.knowledge` | `knowledge-service` | Upload, limits, extraction, chunking, embeddings, retrieval |
| `com.decisiondesk.assistant` | `assistant-service` | Assistant token, embed code, chat page, `/api/ask` orchestration, usage |
| `com.decisiondesk.decision` | `decision-service` | System 1 boundary: typed decisions, parallel fan-out, combiner |
| `com.decisiondesk.dashboard` | `frontend` (nginx) | Serves the built React dashboard from Spring Boot static resources, SPA fallback |
| `com.decisiondesk.common` | `common` + `api-gateway` | `ProblemDetail` handler, `TenantContext`, JWT utils, the two Spring Security filter chains |

Each package keeps the same internal layout ADR-0001 and 02-architecture planned (`api`, `application`, `domain`,
`infrastructure`), so the AI/decision boundaries the brief grades are still visible in the code, just as packages
instead of network calls. What a planned HTTP call would have been (`assistant` → `knowledge` `/internal/retrieve`,
`assistant` → `decision` `/internal/decisions/evaluate`) is now a direct, injected method call in the same JVM.

## Alternatives considered

| Option | Why not |
|---|---|
| Build the four services and gateway as planned | The time ADR-0001 worried about did get spent elsewhere (the decision pipeline, Laya's real wire format, tenant isolation); five deployables would have meant less of that, not more |
| Keep microservices but skip the gateway | Still pays for Docker networking and internal auth between services for no MVP benefit once there is only one caller (`assistant`) of the other three |

## Consequences

- **Positive:** one Flyway history instead of five; one Docker image instead of six; no internal-auth header, no
  service-to-service timeouts or retries to tune; the whole AI pipeline (plan → retrieve → decide → combine →
  explain) is one in-process call stack, which is easier to trace and to test.
- **Negative:** the package boundaries are a convention, not a deployment boundary — nothing stops a future change
  from reaching across them the way a network call physically couldn't. Mitigated the same way ADR-0001 already
  asked for: keep calls behind the same ports/interfaces (`RetrievalService`, `DecisionPipeline`, `SystemOneClient`)
  so a boundary could still become a real service later without restructuring the call sites.
- **Docs updated to match:** [02-architecture](../02-architecture.md), [10-deployment](../10-deployment.md),
  [PROGRESS.md](../PROGRESS.md), the README. [ADR-0002](0002-pgvector.md)'s schema-per-service detail is amended
  there, not here, since the rest of that decision (pgvector, HNSW, explicit SQL) is unchanged.
