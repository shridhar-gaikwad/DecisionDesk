# 02 — Architecture

Source: plan §3 (D1, D2, D16, D17), §5, §15.6. Labels: see [01-requirements](01-requirements.md#labels).

**As built:** one Spring Boot application, not the four services + gateway this doc originally planned. ADR-0001
named a Modulith fallback for exactly this; [ADR-0007](adr/0007-single-module-app.md) records taking it.

## Overview

One Spring Boot app, package-per-concern instead of service-per-deployable. `AskService` orchestrates
`POST /api/ask` as a direct, in-process call chain: it calls `RetrievalService` for retrieval, Ollama for
understanding and wording, and `DecisionPipeline` for System 1 decisions. All models run locally: Ollama
(`qwen3:8b` chat, `nomic-embed-text` embeddings) and Laya (`laya-serve`) [C].

```mermaid
flowchart LR
  subgraph clients["Clients"]
    D["Admin dashboard<br/>(React, built and served by the app)"]
    W["Chat widget<br/>(iframe on an external site)"]
  end
  subgraph app["Spring Boot app (one process)"]
    SEC["Security: admin JWT chain + visitor token chain"]
    ID["identity"]
    K["knowledge"]
    A["assistant"]
    DEC["decision"]
    A -->|"retrieve(orgId, queries)"| K
    A -->|"evaluate typed decisions"| DEC
  end
  D -->|JWT| SEC
  W -->|assistant token| SEC
  SEC --> ID
  SEC --> K
  SEC --> A
  A -->|"understand / explain (chat)"| OL[("Ollama<br/>qwen3:8b + nomic-embed-text")]
  K -->|embeddings| OL
  DEC -->|"POST /v1/systemone"| S1[("Laya System 1<br/>laya-serve")]
  ID --> PG[("PostgreSQL + pgvector<br/>one schema: decisiondesk")]
  K --> PG
  A --> PG
  K --> FS[("PDF volume<br/>private, never served")]
```

Source: [diagrams/high-level-architecture.mmd](diagrams/high-level-architecture.mmd)

## Module catalogue

Every module lives in one JVM; "calls" below are direct method calls on an injected Spring bean, not network
hops. Ports are the one app's listening port, not per-module ports [R].

| Package | Responsibility | Owns | HTTP routes | Calls | Port |
|---|---|---|---|---|---|
| `com.decisiondesk.common` | `ProblemDetail` handler, `TenantContext`, JWT utils, the two Spring Security filter chains (admin JWT + visitor token), rate limiting | nothing | — | nothing | — |
| `com.decisiondesk.identity` | Registration, login, JWT issue, org profile | `organization`, `app_user` tables | `/api/auth/**`, `/api/me` | nothing | 8080 |
| `com.decisiondesk.knowledge` | Upload + limits, file storage, PDF extraction, chunking, embedding, retrieval, delete/reprocess | `document`, `document_chunk` tables; PDF volume | `/api/documents/**` | Ollama embeddings | 8080 |
| `com.decisiondesk.assistant` | Assistant token + config, embed code, chat page, `/api/ask` orchestration, LLM calls, usage stats | `assistant`, `question_log` tables | `/api/assistant/**`, `/api/usage`, `/api/ask`, `/api/public/**`, `/a/{token}` | `knowledge.RetrievalService`, `decision.DecisionPipeline`, Ollama chat | 8080 |
| `com.decisiondesk.decision` | Typed decision execution: validate, fan out in parallel to System 1, normalise, apply confidence thresholds, combine into a verdict | nothing (stateless) | nothing (called in-process) | Laya `/v1/systemone` | 8080 |
| `com.decisiondesk.dashboard` | Serves the built React dashboard (static resources) with an SPA fallback for its client-side routes | nothing | `/`, `/login`, `/register`, `/documents`, `/assistant`, `/usage`, `/assets/**` | nothing | 8080 |
| `laya` (third party, separate container) | System 1 runtime | model weights | `POST /v1/systemone` | none | 8000 |
| `ollama` (third party, separate container/process) | Chat + embedding models | model files | Ollama HTTP API | none | 11434 |

Rejected or deferred [R]:

| Candidate | Why not |
|---|---|
| Separate "LLM service" | Spring AI already is that abstraction; it would add a network hop for nothing |
| Message broker (Kafka/RabbitMQ) | No event requirement; ingestion runs async in-process on virtual threads. See [ADR-0006](adr/0006-no-message-broker.md) |
| Separate vector DB | pgvector keeps the tenant filter and vector search in one SQL statement. See [ADR-0002](adr/0002-pgvector.md) |
| Four services + gateway (the original plan) | Would have spent the time box on Docker networking and internal auth instead of the AI/decision work the brief grades. See [ADR-0001](adr/0001-microservices.md), [ADR-0007](adr/0007-single-module-app.md) |

Why `assistant` owns the LLM calls: decomposition and answer writing are part of the question workflow. Keeping
them next to the orchestrator avoids an extra layer for no benefit. The LLM sits behind a `ChatClient` (Spring AI),
so the model or provider can still change without touching callers [R].

Why the assistant row is created lazily [R]: on the first `GET /api/assistant` for an org, `AssistantService`
creates its row, so registration needs no extra step up front.

## Data ownership

- One PostgreSQL instance, **one schema** (`decisiondesk`) and **one DB role** [C] — amended from the original
  per-service-schema plan now that there is one process; see [ADR-0002](adr/0002-pgvector.md)'s amendment.
- One Flyway migration history (`src/main/resources/db/migration`), shared by every module [R].
- `document.organization_id` / `question_log.organization_id` etc. reference `organization.id` as a normal FK —
  real foreign keys, not the logical cross-schema references the microservices plan would have needed.
- PDF bytes live only on the `pdf-files` volume (`${PDF_STORAGE_DIR}/{orgId}/{documentId}.pdf`). No HTTP route
  serves it [E §11].

## Communication

### External (through Spring MVC's own dispatcher — there is no gateway)

| Path | Handled by | Auth |
|---|---|---|
| `/api/auth/**` | `identity` | none (public) |
| `/api/me` | `identity` | JWT |
| `/api/documents/**` | `knowledge` | JWT |
| `/api/assistant/**`, `/api/usage` | `assistant` | JWT |
| `/api/ask`, `/api/public/**`, `/a/**`, `/widget/**`, `/demo/**` | `assistant` | none at the edge; assistant token checked by the endpoint; rate limited |
| `/`, `/login`, `/register`, `/documents`, `/assistant`, `/usage`, `/assets/**` | `dashboard` | none (static shell; the dashboard's own JS attaches the JWT to each `/api/...` call it makes) |
| `/**` (anything else) | — | JWT required (`anyRequest().authenticated()`) |

Two Spring Security filter chains do the auth: a visitor chain (`@Order(1)`, matches the token/widget paths above,
`permitAll()`, token checked downstream by the endpoint) and an admin chain (`@Order(2)`, everything else, OAuth2
resource-server JWT validation). See [SecurityConfig](../src/main/java/com/decisiondesk/common/security/SecurityConfig.java)
and [08-security](08-security.md).

### Internal (module to module)

```mermaid
flowchart TB
  AS["assistant.application.AskService"]
  KN["knowledge.application.RetrievalService"]
  DE["decision.DecisionPipeline"]
  AS -->|"retrieve(orgId, queries) — in-process"| KN
  AS -->|"evaluate(decisions) — in-process"| DE
  KN -.->|never calls| AS
  DE -.->|never calls back| AS
```

- **In-process method calls** on injected Spring beans. No REST, no gRPC, no messaging, no internal auth header —
  the planned `X-Internal-Key` filter and `/internal/**` routes don't exist, because there is no network boundary
  to protect between modules.
- **Tenant:** `orgId` travels as a plain method argument (`TenantContext`), always taken from the validated JWT or
  assistant-token lookup, never from the visitor [E §11].
- **Call graph is a DAG:** only `assistant` calls `knowledge` and `decision`. No callbacks, no cycles.
- **Timeouts that still matter (start values, tune)** [R] — only the calls that cross a real network boundary:

| Call | Connect | Read | Retry |
|---|---|---|---|
| decision → Laya, per decision | 1 s | 3 s | 1 |
| assistant → Ollama chat | 2 s | 180 s (`OLLAMA_READ_TIMEOUT`) | 1 |
| knowledge → Ollama embeddings, per batch | 2 s | 30 s | 1 |

- **Transactions:** local only (one database, one process); a request that touches identity, knowledge and
  assistant tables can still share one Spring `@Transactional` boundary where it needs to [I].

## Ports and adapters

Each module uses a light hexagonal layout: `api` (controllers, DTOs), `application` (use cases), `domain`
(records, rules), `infrastructure` (JPA, HTTP clients, Spring AI) [R] — unchanged from the original plan; only
the deployment unit around the modules changed.

| Port | Module | Adapters (built in bold) |
|---|---|---|
| `ChatClient` (Spring AI) | assistant | **Ollama `qwen3:8b` via Spring AI** |
| `EmbeddingModel` (Spring AI) | knowledge | **Ollama `nomic-embed-text` via Spring AI** |
| `RetrievalService` | assistant calls it; implemented in knowledge | **direct method call, in-process** |
| `DecisionPipeline` | assistant calls it; implemented in decision | **direct method call, in-process** |
| — (no port interface) | `DecisionService` calls directly | **`SystemOneClient`** (Laya, `/v1/systemone`) and **`RuleAdapter`** (numeric comparisons) |
| PDF storage | knowledge | **local volume** (`PDF_STORAGE_DIR`) |

## Code layout (as built)

```text
decisiondesk/                          groupId com.decisiondesk, artifactId decisiondesk, single module
├── pom.xml                            Java 25, Spring Boot 4.1.x, Spring AI 2.0.x
├── Dockerfile                         multi-stage: Maven+JDK25 build, eclipse-temurin:25-jre run
├── docker-compose.yml                 postgres, ollama + ollama-init, laya, app
├── .env.example
├── mvnw, mvnw.cmd, .mvn/
└── src/main/java/com/decisiondesk/
    ├── DecisionDeskApplication.java
    ├── api/                           InfoController
    ├── common/
    │   ├── security/                  SecurityConfig, JwtTokenService, SecurityProblemHandler
    │   └── web/                       ProblemDetail advice, TenantContext
    ├── config/                        DecisionDeskProperties (typed config, see .env.example)
    ├── identity/{api,application,domain,infrastructure}/
    ├── knowledge/{api,application,domain,infrastructure}/
    ├── assistant/{api,application,domain,infrastructure}/
    │   └── src/main/resources/{prompts/,static/widget/}
    ├── decision/{plan,system1,combine}/
    └── dashboard/api/                 DashboardSpaController (SPA fallback)
```

`sample-data/` (seed PDFs + `questions.json`) and `scripts/` (isolation check, spike scripts) sit outside `src/`,
at the repo root.

Kept from the original plan, exactly as it read: "if day 1 slips, the services can collapse into one Spring
Modulith app with the same module boundaries" ([ADR-0001](adr/0001-microservices.md)) — this is that outcome.
