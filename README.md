# DecisionDesk

Multi-tenant AI Knowledge & Decision Assistant. Organizations upload PDFs and get an embeddable assistant that answers from their own documents with page-level citations (`Scholarship_Rules.pdf — Page 4`). An LLM understands the question, a **System 1 decision model** makes the typed decisions, **Java combines them**, and the LLM writes the grounded answer — or says plainly that the knowledge base does not cover the question.

> **Status:** design phase. The repository holds a single-module Spring Boot skeleton; the documents below describe the target system. Built as a take-home assignment. Progress by milestone: [docs/PROGRESS.md](docs/PROGRESS.md).

## How a question is answered

1. **Identify the tenant** from the assistant token (never from the request body).
2. **Understand** — the LLM (`qwen3:8b`) extracts facts, writes search queries and splits the question into typed sub-questions (Boolean, Choice, Score, Classification).
3. **Retrieve** — org-filtered vector search over the organization's own PDF chunks.
4. **Decide** — the System 1 model (Laya) answers each sub-question in parallel, with probabilities.
5. **Combine** — deterministic Java (three-valued logic + confidence thresholds) produces the verdict.
6. **Explain** — the LLM writes the answer from the fixed verdict and the numbered sources; Java attaches the `File.pdf — Page N` references.

Example: *"I'm a 2nd-year student with a 3.6 GPA and a sports scholarship. Am I eligible for the merit scholarship?"* → 3 decisions (year, GPA, stacking rule) → `ELIGIBLE (reduced amount)`, citing pages 4 and 6. Walkthrough in [05-ai-decision-pipeline](docs/05-ai-decision-pipeline.md#worked-example-the-scholarship-question).

## Architecture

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

| Service | Responsibility |
|---|---|
| `api-gateway` | Single public origin, routing, JWT pre-check, rate limiting, CORS |
| `identity-service` | Organization registration, admin login, JWT |
| `knowledge-service` | PDF upload and limits, extraction, chunking, embeddings, tenant-filtered retrieval |
| `assistant-service` | Assistant token and embed code, `/api/ask` orchestration, LLM calls, combiner, usage stats |
| `decision-service` | System 1 boundary: typed decisions run in parallel against Laya, plus a rule adapter |

Details: [02-architecture](docs/02-architecture.md).

## Tech stack

| Area | Choice |
|---|---|
| Language / framework | Java 25 · Spring Boot 4.1.x · Spring AI 2.0.x · Maven (multi-module) |
| Gateway / security | Spring Cloud Gateway (Server WebMVC) · Spring Security 7 · JWT (HS256) · BCrypt |
| Data | PostgreSQL 17 + pgvector (`vector(768)`, HNSW) · one schema per service · Flyway |
| LLM / embeddings | Ollama: `qwen3:8b` (chat), `nomic-embed-text` (768 dims) — free and local |
| System 1 | Laya via `laya-serve` (`POST /v1/systemone`, Jev-compatible API) |
| PDF | Apache PDFBox 3 |
| Tests | JUnit 5 · Mockito · AssertJ · Testcontainers · WireMock |
| Frontend | React (Vite) dashboard · vanilla-JS chat widget |
| Run | Docker Compose — no Kafka, Eureka or Config Server in the MVP |

## Getting started

### Today: the skeleton

Prerequisites: JDK 25, Maven 3.9+.

```bash
mvn spring-boot:run
```

Check it is running: <http://localhost:8080/api/info> and <http://localhost:8080/actuator/health>.

```bash
mvn clean verify
```

### Target: full stack with Docker Compose (placeholder — not available yet)

Prerequisites: Docker, ~16 GB RAM, ~20 GB free disk (GPU optional).

```bash
cp .env.example .env          # fill in secrets
docker compose up -d --build  # first run downloads ~6 GB of models
./test-data/seed.sh           # registers two orgs, uploads PDFs, prints assistant URLs
```

Then open <http://localhost:8080>. See [10-deployment](docs/10-deployment.md).

## Documentation

| Doc | Contents |
|---|---|
| [01 Requirements](docs/01-requirements.md) | FR/NFR with IDs, MoSCoW, acceptance criteria, traceability |
| [02 Architecture](docs/02-architecture.md) | Services, responsibilities, data ownership, communication |
| [03 Multi-tenancy](docs/03-multi-tenancy.md) | Tenant resolution, enforcement layers, pitfalls |
| [04 Knowledge base & RAG](docs/04-knowledge-rag.md) | Ingestion, chunking, embeddings, retrieval, grounding |
| [05 AI decision pipeline](docs/05-ai-decision-pipeline.md) | LLM + System 1 + combiner, decision types, scholarship example |
| [06 Database](docs/06-database.md) | Entities, ER diagram, indexes |
| [07 API](docs/07-api.md) | Endpoints, examples, error codes |
| [08 Security](docs/08-security.md) | Threats and mitigations |
| [09 Testing](docs/09-testing.md) | Test layers, isolation scenarios, the 12 test questions |
| [10 Deployment](docs/10-deployment.md) | Docker Compose, configuration, hardware |
| [Progress checklist](docs/PROGRESS.md) | Milestones M0–M10 with task IDs, current status, how to resume |
| [Assessment plan (.docx)](docs/DecisionDesk-Assessment-Plan.docx) | The approved plan these docs are derived from |

Diagram sources (Mermaid): [docs/diagrams](docs/diagrams).

## Architecture decisions

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-microservices.md) | Lean microservices behind one gateway |
| [0002](docs/adr/0002-pgvector.md) | PostgreSQL + pgvector as the only datastore |
| [0003](docs/adr/0003-tenancy-shared-tables.md) | Shared tables with `organization_id` |
| [0004](docs/adr/0004-system1-laya.md) | Laya as the System 1 decision model |
| [0005](docs/adr/0005-local-ollama-models.md) | Free local models on Ollama |
| [0006](docs/adr/0006-no-message-broker.md) | No message broker in the MVP |

## Labels used in the docs

| Label | Meaning |
|---|---|
| **[E]** Explicit | Stated in the assignment brief (`[E §3]` = section 3) |
| **[I]** Inferred | Not stated, but needed for an explicit requirement to work |
| **[R]** Recommended | Our suggestion; can be cut if time runs short |
| **[C]** Constraint | Locked project decision, not from the brief |

## Branching

All development happens on the `dev` branch.
