# 02 — Architecture

Source: plan §3 (D1, D2, D16, D17), §5, §15.6. Labels: see [01-requirements](01-requirements.md#labels).

## Overview

Four domain services sit behind one gateway [C]. Each owns one data set or one AI capability. `assistant-service` orchestrates `POST /api/ask`: it calls `knowledge-service` for retrieval, Ollama for understanding and wording, and `decision-service` for System 1 decisions. All models run locally: Ollama (`qwen3:8b` chat, `nomic-embed-text` embeddings) and Laya (`laya-serve`) [C].

```mermaid
flowchart LR
  subgraph clients["Clients"]
    D["Admin dashboard<br/>(React)"]
    W["Chat widget<br/>(iframe on an external site)"]
  end
  D -->|JWT| G[api-gateway]
  W -->|assistant token| G
  G --> I[identity-service]
  G --> K[knowledge-service]
  G --> A[assistant-service]
  A -->|"retrieve (orgId, queries)"| K
  A -->|evaluate typed decisions| DS[decision-service]
  A -->|"understand / explain (chat)"| OL[("Ollama<br/>qwen3:8b + nomic-embed-text")]
  K -->|embeddings| OL
  DS -->|"POST /v1/systemone"| S1[("Laya System 1<br/>laya-serve")]
  I --> PG[("PostgreSQL + pgvector<br/>one schema per service")]
  K --> PG
  A --> PG
  K --> FS[("PDF volume<br/>private, never served")]
```

Source: [diagrams/high-level-architecture.mmd](diagrams/high-level-architecture.mmd)

## Service catalogue

Ports are recommendations for local runs [R].

| Service | Responsibility | Owns | External APIs | Internal APIs | Calls | Port |
|---|---|---|---|---|---|---|
| `api-gateway` | Single public origin; routing; JWT pre-check on admin routes; rate limit on `/api/ask`; CORS; body-size limit; serves the frontend | nothing | proxies all | none | all services, frontend | 8080 |
| `identity-service` | Registration, login, JWT issue, org profile | schema `identity`: `organization`, `app_user` | `/api/auth/**`, `/api/me` | none | none | 8081 |
| `knowledge-service` | Upload + limits, file storage, PDF extraction, chunking, embedding, retrieval, delete/replace/reprocess | schema `knowledge`: `document`, `document_chunk`; PDF volume | `/api/documents/**` | `POST /internal/retrieve` | Ollama embeddings | 8082 |
| `assistant-service` | Assistant token + config, embed code, chat page, `/api/ask` orchestration, LLM calls, combiner, usage stats | schema `assistant`: `assistant`, `question_log`, `decision_trace` | `/api/assistant/**`, `/api/usage`, `/api/ask`, `/api/public/**`, `/a/{token}` | none | knowledge, decision, Ollama chat | 8083 |
| `decision-service` | Typed decision execution: validate, fan out in parallel to System 1 / rule adapter, normalise, apply confidence thresholds | none (stateless) | none | `POST /internal/decisions/evaluate` | Laya `/v1/systemone` | 8084 |
| `frontend` | React dashboard, vanilla-JS chat widget, `demo-site.html` | none | static files via gateway | none | gateway | 80 |
| `laya` (third party) | System 1 runtime | model weights | none | `POST /v1/systemone` | none | 8000 |
| `ollama` (third party) | Chat + embedding models | model files | none | Ollama HTTP API | none | 11434 |

Rejected or deferred [R]:

| Candidate | Why not |
|---|---|
| Separate "LLM service" | Spring AI already is that abstraction; it would add a network hop for nothing |
| Message broker (Kafka/RabbitMQ) | No event requirement; ingestion runs async in-process. See [ADR-0006](adr/0006-no-message-broker.md) |
| Eureka / Consul | Compose DNS resolves `http://knowledge-service:8082` |
| Spring Cloud Config Server | Env vars + `.env` are enough |
| Separate vector DB | pgvector keeps the tenant filter and vector search in one SQL statement. See [ADR-0002](adr/0002-pgvector.md) |

Why `assistant-service` owns the LLM calls: decomposition and answer writing are part of the question workflow. Keeping them next to the orchestrator saves two network hops. The LLM sits behind a `LanguageModelPort`, so it can still move later [R].

Why the assistant row is created lazily [R]: on the first `GET /api/assistant` for an org, `assistant-service` creates its row. Registration then needs no cross-service call, and `identity-service` stays without outbound calls.

## Data ownership

- One PostgreSQL instance, **one schema and one DB user per service** (`identity`, `knowledge`, `assistant`) [C]. A user has rights only on its own schema.
- A service never reads another service's schema; it calls the owner's API [R].
- Cross-schema links (`document.organization_id` → `identity.organization.id`) are **logical** references, not database FKs.
- Each service runs its own Flyway migrations from `src/main/resources/db/migration` [R].
- PDF bytes live only on the `pdf-files` volume, owned by `knowledge-service`, under `{orgId}/{documentId}.pdf`. No HTTP route serves it [E §11].

## Communication

### External (through the gateway)

| Path | Routed to | Auth at the gateway |
|---|---|---|
| `/api/auth/**` | identity-service | none (public) |
| `/api/me` | identity-service | JWT |
| `/api/documents/**` | knowledge-service | JWT |
| `/api/assistant/**`, `/api/usage` | assistant-service | JWT |
| `/api/ask`, `/api/public/**`, `/a/**` | assistant-service | none at gateway; token checked by the service; rate limited |
| `/internal/**` | **not routed** | — |
| `/**` (everything else) | frontend | none |

The gateway checks the JWT early, and every service validates it again as a Spring Security resource server [R]. Defence in depth: a service never trusts that the gateway checked.

### Internal (service to service)

```mermaid
flowchart TB
  GW[api-gateway]
  ID[identity-service]
  KN[knowledge-service]
  AS[assistant-service]
  DE[decision-service]
  GW -->|"/api/auth/**, /api/me"| ID
  GW -->|"/api/documents/**"| KN
  GW -->|"/api/assistant/**, /api/usage, /api/ask, /api/public/**, /a/{token}"| AS
  AS -->|"POST /internal/retrieve<br/>X-Internal-Key"| KN
  AS -->|"POST /internal/decisions/evaluate<br/>X-Internal-Key"| DE
  KN -.->|never calls| AS
  DE -.->|never calls back| AS
  ID -.->|no outbound calls| GW
```

Source: [diagrams/service-interaction.mmd](diagrams/service-interaction.mmd)

- **Synchronous REST** with Spring `RestClient` + HTTP interface clients [C/R]. No gRPC, no messaging.
- **Auth:** shared `X-Internal-Key` header from env (`INTERNAL_API_KEY`), checked by a filter on `/internal/**` only [R]. Production: mTLS.
- **Tenant:** `orgId` travels in the internal request body. The caller always takes it from the validated JWT or assistant-token lookup, never from the visitor [E §11].
- **Call graph is a DAG:** only `assistant-service` calls other services. No callbacks, no cycles.
- **Timeouts (start values, tune)** [R]:

| Call | Connect | Read | Retry |
|---|---|---|---|
| assistant → knowledge `/internal/retrieve` | 1 s | 5 s | none |
| assistant → decision `/internal/decisions/evaluate` | 1 s | 10 s overall | none (decision-service retries per call) |
| decision → Laya, per decision | 1 s | 3 s | 1 |
| assistant → Ollama chat | 2 s | 60 s | 1 |
| knowledge → Ollama embeddings, per batch | 2 s | 30 s | 1 |

- **Transactions:** local only. No cross-service transaction is needed; registration lives entirely in `identity-service` [I].

## Ports and adapters

Each service uses a light hexagonal layout: `api` (controllers, DTOs), `application` (use cases), `domain` (records, rules), `infrastructure` (JPA, HTTP clients, Spring AI) [R].

| Port | Service | Adapters (MVP in bold) |
|---|---|---|
| `LanguageModelPort` | assistant | **Ollama via Spring AI `ChatClient`**; any other Spring AI starter |
| `EmbeddingPort` | knowledge | **Ollama `nomic-embed-text` via Spring AI `EmbeddingModel`** |
| `KnowledgeSearchPort` | assistant | **HTTP client → `/internal/retrieve`** |
| `DecisionPort` | assistant | **HTTP client → `/internal/decisions/evaluate`** |
| `DecisionModelPort` | decision | **`SystemOneHttpAdapter` (Laya)**, **`RuleAdapter`**, `LlmStructuredAdapter` (fallback, off by default) |
| `FileStoragePort` | knowledge | **local volume**; S3/MinIO later |

## Code layout (target)

The repo is a single-module skeleton today. Milestone M1 turns it into a Maven multi-module build [R]:

```text
decisiondesk/                  groupId com.decisiondesk, artifactId decisiondesk-parent
├── pom.xml                    parent: Java 25, Spring Boot 4.1.x, Spring AI 2.0.x, Spring Cloud BOMs
├── docker-compose.yml
├── .env.example
├── common/                    ProblemDetail handler, TenantContext, JWT utils, internal-key filter
├── api-gateway/
├── identity-service/          com.decisiondesk.identity.{api,application,domain,infrastructure}
├── knowledge-service/         com.decisiondesk.knowledge.{…,infrastructure.{pdf,storage,embedding,search}}
├── assistant-service/         com.decisiondesk.assistant.{…,application.{ask,plan,combine},infrastructure.{llm,clients}}
│   └── src/main/resources/{prompts/,static/widget/}
├── decision-service/          com.decisiondesk.decision.{api,domain.{spec,result},adapter.{systemone,rule,llm}}
├── frontend/                  React (Vite) dashboard + demo-site.html
├── infra/laya/                Dockerfile for laya-serve
└── test-data/                 PDFs per org, questions.json, seed script
```

Keep `common` thin: if day 1 slips, the services can collapse into one Spring Modulith app with the same module boundaries (fallback in [ADR-0001](adr/0001-microservices.md)).
