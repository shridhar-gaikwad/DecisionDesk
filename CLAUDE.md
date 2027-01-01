# CLAUDE.md

This file applies **only to the `feature/microservices-restructure` branch**. It does not exist on `main`/`dev`/`master` — those branches still describe the original monolith (see `docs/*.md` there). Delete or rewrite this file if it is ever merged back, since the architecture it describes supersedes the monolith's.

## Architecture

This branch restructures the DecisionDesk monolith into 6 independent backend services behind an API Gateway. The React dashboard is explicitly out of scope here — it is deployed separately and only consumes these services' REST APIs.

Split rule: **Java owns business/CRUD/auth; Python owns everything AI (RAG, LLM calls, decision-making).** Each service is its own standalone project with its own `pom.xml`/`pyproject.toml` — not a parent-aggregator/monorepo build.

| # | Service | Language | Status | Responsibility |
|---|---|---|---|---|
| 1 | `api-gateway` | Java | ✅ built | Single entry point: routing, JWT validation (decode-only), rate limiting, circuit breakers |
| 2 | `documents-service` | Java | ✅ built | Org/user auth (registration, login, JWT issuance), document upload/validation/storage/metadata, assistant config CRUD (token, embed code, demo mode) |
| 3 | `audit-service` | Java | ⏳ not started | Question/answer logs, decision traces, usage analytics for the dashboard |
| 4 | `ingestion-rag-service` | Python (FastAPI) | ✅ built | PDF extraction, chunking, embeddings, pgvector read/write, hybrid vector+keyword retrieval |
| 5 | `decision-service` | Python (FastAPI) | ✅ built | Typed Boolean/Choice decision evaluation, three-valued combination logic, verdict + confidence + trace |
| 6 | `assistant-service` | Python (FastAPI) | ✅ built | `/api/ask` brain: LLM understand → retrieve (Ingestion) → decide (Decision) → LLM explain |

Services live under `services/<service-name>/`. Being built **one service at a time** — do not start the next until the current one is confirmed working. Only `audit-service` remains.

### Request flow / auth model

JWT (HS256) is validated **only at the Gateway**. The Gateway then forwards resolved identity downstream as plain headers: `X-Org-Id`, `X-User-Id`, `X-Role`. Downstream services trust these headers without re-validating a JWT, because they are not reachable outside the Docker Compose network. Each service that needs them reads tenant context from these headers, not from a decoded token.

Service-to-service calls use `/internal/**` paths, which bypass the Gateway and have no JWT/header requirement — they rely purely on not being published outside the compose network. Examples: Ingestion Service posts processing status back to Documents Service; Assistant Service resolves a visitor's assistant token via Documents Service rather than touching its DB directly.

### Data

One shared PostgreSQL instance; each service owns its own tables with **no cross-service foreign keys**. Cross-service references (e.g. a chunk's `document_id`) are plain UUIDs validated via API call, not DB constraints. Flyway manages migrations for the Java services; Ingestion & RAG Service (its only Python service with a database) uses its own lightweight SQL-file runner instead. Concrete example of the no-FK rule: `document_chunk` has no FK to `document`, so Assistant Service resolves a retrieved chunk's `document_id` to a filename via Documents Service's `GET /internal/documents/filenames` rather than a join.

## Tech stack

**Java services** (`api-gateway`, `documents-service`, and planned `audit-service`):
- Java 25
- Spring Boot 4.1.3 — note the modularized security autoconfiguration in this version: `org.springframework.boot.security.autoconfigure.*` and `org.springframework.boot.security.oauth2.server.resource.autoconfigure.*`, not the pre-4.1 `org.springframework.boot.autoconfigure.security.*` packages
- `spring-boot-starter-webmvc` (not `-web`), `spring-boot-starter-validation`, `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway` + `flyway-database-postgresql`, `spring-boot-starter-security-oauth2-resource-server` (JWT encode/decode via Nimbus only — full Spring Security auto-config is excluded, see below), `spring-boot-starter-actuator`, `spring-boot-configuration-processor`
- PostgreSQL 17 driver + pgvector (Ingestion Service only)
- Apache PDFBox 3.0.8 (Documents Service, PDF validation/extraction)
- BCrypt (password hashing), AES-256-GCM (assistant token encryption), SHA-256 (assistant token lookup hash)
- Maven; each service packaged as its own executable jar; multi-stage Docker build (`maven:3.9-eclipse-temurin-25` → `eclipse-temurin:25-jre`)

**Python services** (`ingestion-rag-service`, `decision-service`, `assistant-service` — all built):
- FastAPI, `uvicorn[standard]`, `httpx` for service-to-service calls, Pydantic v2 (`BaseModel`/`BaseSettings`) for request/response shapes and env-driven config
- `ingestion-rag-service`: `asyncpg` (raw SQL, no ORM) + pgvector for chunk storage and hybrid (vector + full-text, RRF-fused) retrieval; `pypdf` for extraction; `regex` (not stdlib `re`) wherever the ported Java relied on `\p{L}`/`\p{Ll}` Unicode property classes; a lightweight idempotent SQL-file migration runner (`db_bootstrap.py`) instead of Alembic/Flyway for its one table
- `decision-service`: stateless (no DB) — calls Ingestion's `/internal/retrieve` per decision and Laya's `/v1/systemone`; never calls an LLM
- `assistant-service`: stateless (no DB) — the only service making LLM calls (Ollama's native `/api/chat`, not Spring AI), for the plan ("understand") and explain/generate steps; orchestrates calls to Documents Service (token/readiness/filenames), Ingestion (retrieval) and Decision Service (typed decisions)
- Ollama (qwen3:8b) for LLM understand/explain steps; `nomic-embed-text` for embeddings (Ingestion Service only)
- Laya (`laya-serve`, `/v1/systemone`) for non-generative System-1 typed decisions — unless the open question below is resolved in favor of a Python-native model
- Synchronous REST between Assistant → Documents/Ingestion/Decision; no message queue at this scale
- Multi-stage Docker build (`python:3.13-slim`), non-root user, `/health` + `curl`-based `HEALTHCHECK`, same pattern across all three

**Cross-cutting**
- PostgreSQL 17 + pgvector, shared instance, one schema/table-set per service
- Redis — embedding/answer caching, Gateway rate-limit counters
- OpenTelemetry tracing + Prometheus/Grafana metrics across all 6 services
- mTLS or internal API keys between services (not yet implemented); JWT validated only at the Gateway edge
- Docker Compose for local orchestration (Postgres+pgvector, Ollama, Laya, all 6 services) — not yet wired up

## Known security-sensitive detail

Spring Boot 4.1's `ServletWebSecurityAutoConfiguration` installs a default HTTP-Basic/form-login filter chain that is **not** gated on a `JwtDecoder` bean existing. Every Java service that pulls in `spring-boot-starter-security-oauth2-resource-server` but does **not** want Spring's default security must explicitly exclude `ServletWebSecurityAutoConfiguration` (alongside `SecurityAutoConfiguration` and `UserDetailsServiceAutoConfiguration`) in its `@SpringBootApplication(exclude = {...})`, or every endpoint — including public ones like `/api/auth/register` — gets locked behind Basic Auth. Already applied in `documents-service`; apply the same exclusions in `audit-service` when it's built.

## Open questions (from the restructuring plan)

- Should auth stay inside Documents Service, or move to a separate Identity service later?
- Keep Laya for Decision Service's System-1 model, or move to a Python-native model (scikit-learn/PyTorch)?
