# DecisionDesk

**A multi-tenant AI Knowledge & Decision Assistant — where every answer is grounded, cited, and (when it
matters) actually *decided*, not just generated.**

<p align="left">
  <img src="https://img.shields.io/badge/Java-25-orange" />
  <img src="https://img.shields.io/badge/Spring%20Boot-4.1.x-brightgreen" />
  <img src="https://img.shields.io/badge/Spring%20AI-2.0.x-6DB33F" />
  <img src="https://img.shields.io/badge/PostgreSQL-17%20%2B%20pgvector-336791" />
  <img src="https://img.shields.io/badge/React-19-61DAFB" />
  <img src="https://img.shields.io/badge/LLM-Ollama%20(local)-000000" />
  <img src="https://img.shields.io/badge/Deploy-Docker%20Compose-2496ED" />
</p>

## Purpose

Most "AI assistant over your documents" demos are just `question → LLM → answer`, and that falls apart the
moment a question needs a real *decision* — eligibility, a yes/no with conditions, a policy category — instead
of a paragraph.

DecisionDesk answers a sharper question: **can an LLM understand and explain, while something more reliable
actually decides?** Each organization uploads its own PDF policies and gets back one embeddable assistant.
Visitors ask questions in plain English; the assistant answers strictly from that organization's own documents,
with page-level citations (`Scholarship_Rules.pdf — Page 4`) — and for questions that need structured judgment,
the verdict comes from a dedicated decision layer, not the language model's imagination.

> **Status:** working end to end — upload, retrieval, the decision pipeline, the embeddable chat widget, the admin
> dashboard and tenant isolation are all built and tested. Built as a take-home assignment, as **one Spring Boot
> module** rather than the microservices-plus-gateway split the plan originally called for; see
> [ADR-0007](docs/adr/0007-single-module-app.md) for why. Progress detail: [docs/PROGRESS.md](docs/PROGRESS.md),
> [docs/STATUS-AND-RUNBOOK.md](docs/STATUS-AND-RUNBOOK.md).

## Key features

- **True multi-tenancy** — every organization's documents, retrieval, decisions, and references are isolated at
  the database-query level by `organization_id`, proven live by `scripts/isolation-check.ps1`, not just by code
  review.
- **Real document pipeline** — PDF upload with enforced limits (page count, file size, document count),
  content-hash dedup, async processing (`PROCESSING → READY/FAILED`), per-page text extraction, and chunking
  that never crosses a page boundary, so every citation points to a real page.
- **Hybrid retrieval** — vector similarity (pgvector + HNSW) fused with full-text keyword search (Reciprocal
  Rank Fusion), gated by a measured similarity floor; below it, the assistant says plainly it doesn't know
  instead of guessing.
- **A genuine three-layer decision architecture** — an LLM that only understands and explains, a separate
  non-generative **System 1** model that decides typed sub-questions with calibrated probabilities, and
  deterministic Java that combines them with three-valued logic into one auditable verdict. See
  [AI architecture](#ai-architecture) below.
- **Decision trace (demo mode)** — a reviewer can switch on a trace showing every sub-decision, its adapter,
  confidence, and how they combined.
- **Drop-in embeddable widget** — one assistant URL plus an iframe snippet any external site can paste in, with
  no login and nothing admin-related exposed.
- **Security by construction** — two independent Spring Security filter chains mean a visitor token structurally
  cannot reach an admin endpoint; PDFs are never served over HTTP; source text reaches the LLM as labelled,
  untrusted blocks to resist prompt injection.
- **Full admin dashboard** — registration/login, document management, assistant configuration & embed code,
  usage analytics — a React SPA served directly by the backend.

## Setup

### Option A: Docker Compose (the whole stack, one command)

Prerequisites: Docker, ~16 GB RAM, ~20 GB free disk (a GPU helps but is not required — this was built and tested
on a CPU-only machine).

```bash
cp .env.example .env            # fill in DB_PASSWORD, JWT_SECRET, ASSISTANT_TOKEN_KEY (see the file's comments)
docker compose up -d --build    # first run downloads ~6 GB of models (qwen3:8b, nomic-embed-text)
docker compose ps                # wait until every service is healthy
```

Open <http://localhost:8080>, register an organization, and upload PDFs from the dashboard. Details, the
topology diagram and hardware notes: [docs/10-deployment.md](docs/10-deployment.md).

### Option B: run locally (how it was actually developed)

Prerequisites: JDK 25, a local PostgreSQL 17 with the `pgvector` extension, Ollama with `qwen3:8b` and
`nomic-embed-text` pulled, and Laya (`laya-serve`) running somewhere reachable (the `scripts/spike/` folder has a
Compose file just for Laya). Fill in `.env` as in Option A, pointing `DB_HOST`/`OLLAMA_BASE_URL`/`SYSTEM1_BASE_URL`
at your local services instead of the compose service names.

```bash
./mvnw spring-boot:run      # http://localhost:8080/api/info, /actuator/health
./mvnw clean verify
```

### Try it with sample data

[`sample-data/`](sample-data/) has two fictional organizations (a university and a company), six PDFs between
them, and a 12-question test script:

```powershell
./sample-data/seed.ps1                      # registers both orgs, uploads PDFs, prints assistant URLs
./scripts/isolation-check.ps1                # proves org A's assistant never answers from org B's documents
```

## How a question is answered

1. **Identify the tenant** from the assistant token (never from the request body).
2. **Understand** — the LLM (`qwen3:8b`) extracts facts, writes search queries and splits the question into typed sub-questions (Boolean, Choice — Score and Classification were planned but not built) — skipped, falling straight to plain RAG, when the question doesn't need a decision or the organization has no ready documents yet.
3. **Retrieve** — org-filtered vector search over the organization's own PDF chunks, gated by a measured similarity floor (`RAG_SIMILARITY_FLOOR`, see [docs/STATUS-AND-RUNBOOK.md §1.9](docs/STATUS-AND-RUNBOOK.md)).
4. **Decide** — the System 1 model (Laya) answers each sub-question in parallel, with probabilities.
5. **Combine** — deterministic Java (three-valued logic + confidence thresholds) produces the verdict.
6. **Explain** — the LLM writes the answer from the fixed verdict and the numbered sources; Java attaches the `File.pdf — Page N` references.

Example: *"I'm a 2nd-year student with a 3.6 GPA and a sports scholarship. Am I eligible for the merit
scholarship?"* → 3 decisions (year, GPA, stacking rule) → `ELIGIBLE (reduced amount)`, citing pages 4 and 6.
Walkthrough in [05-ai-decision-pipeline](docs/05-ai-decision-pipeline.md#worked-example-the-scholarship-question).
In demo mode, the response also carries a step-by-step decision trace (shown as a collapsible panel in the chat
widget) so a reviewer can see each decision's value and confidence, not just the final answer.

## Architecture

One Spring Boot application; packages stand in for what the original plan drew as separate services (the
Modulith fallback [ADR-0001](docs/adr/0001-microservices.md) reserved, taken in
[ADR-0007](docs/adr/0007-single-module-app.md)). Calls between them are direct, in-process method calls, not
network hops.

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

| Package | Responsibility |
|---|---|
| `common` | `ProblemDetail` handler, `TenantContext`, JWT utils, the two Spring Security filter chains |
| `identity` | Organization registration, admin login, JWT |
| `knowledge` | PDF upload and limits, extraction, chunking, embeddings, tenant-filtered retrieval |
| `assistant` | Assistant token and embed code, `/api/ask` orchestration, LLM calls, usage stats |
| `decision` | System 1 boundary: typed decisions run in parallel against Laya, then combined into a verdict |
| `dashboard` | Serves the built React admin dashboard, with an SPA fallback for its client routes |

Details: [02-architecture](docs/02-architecture.md).

## Knowledge base

- Upload: PDF only, ≤ 10 MB, ≤ 10 documents per organization, checked by extension, MIME type and magic bytes;
  duplicates rejected by content hash.
- Processing is async on a virtual-thread executor: `PROCESSING` → `READY` or `FAILED` with a reason (encrypted,
  no extractable text, corrupt, too many pages). A document stuck `PROCESSING` after a restart is marked `FAILED`
  on startup so it isn't silently stuck forever.
- Extraction is per-page (PDFBox), chunked to roughly 500 tokens with ~80-token overlap, never crossing a page
  boundary, so every chunk keeps an accurate page number for citations.
- Each chunk is embedded with Ollama's `nomic-embed-text` (768 dimensions) and stored in `pgvector`, with an HNSW
  index and the tenant's `organization_id` as a plain indexed column, filtered in the same SQL statement as the
  similarity search — never a separate step that could be forgotten.
- Retrieval is hybrid: a vector branch (cosine similarity, HNSW) and a full-text branch (`websearch_to_tsquery`,
  GIN), fused with Reciprocal Rank Fusion, top-k with a measured similarity floor; below the floor the assistant
  says plainly that its knowledge base doesn't cover the question, without ever calling the answer LLM.

Details: [04-knowledge-rag](docs/04-knowledge-rag.md).

## AI architecture

Three different places make decisions, each for what it's actually good at — this split is the part the
assignment weights highest:

- **The LLM (Ollama `qwen3:8b`) plans and explains.** It turns a free-text question into structured facts, search
  queries and typed sub-questions, and later turns a fixed verdict plus numbered sources into prose. It never
  decides the verdict itself.
- **System 1 (Laya) decides.** Each typed sub-question (Boolean / Choice — the brief's minimum of two types;
  Score and Classification were planned but not built) is answered in parallel by a small, fast, non-LLM
  decision model with a calibrated probability, not a free-text guess.
- **Java combines.** `CombinationEngine` applies three-valued logic and confidence thresholds to the decision
  results deterministically — the one piece of this pipeline that is fully auditable and has no model variance.

This keeps the LLM out of the one place a hallucination would be worst (the actual verdict), while still letting
it handle what LLMs are good at: turning free text into structure, and structure back into free text. Full
rationale, the decision types, and a worked multi-decision example:
[05-ai-decision-pipeline](docs/05-ai-decision-pipeline.md).

## Security

- **Two independent Spring Security filter chains**, split by path, not by a flag: admin routes require a signed
  JWT (HS256, 1-hour expiry); the token/widget routes (`/api/ask`, `/a/**`, `/api/public/**`) never run JWT
  validation at all, so an assistant token can't reach admin APIs by construction.
- **Tenant isolation**: every query is scoped to `organization_id`, taken only from the validated JWT or the
  resolved assistant token, never from request input; cross-org lookups 404 instead of leaking existence.
  `scripts/isolation-check.ps1` exercises this live against two real organizations.
- **Assistant tokens**: 32 random bytes, stored as a SHA-256 hash (for lookup) plus an AES-GCM ciphertext (to
  render the embed code again); regenerating invalidates the old one immediately; both rate-limited per token and
  per IP.
- **PDFs** are never rendered or served — only extracted text ever leaves the file; the PDF bytes themselves have
  no HTTP route.
- **Prompt injection**: source chunks are passed to the LLM as delimited, labelled-untrusted blocks; the LLM has
  no tools and no secrets in its context; the verdict comes from Java and Laya, not from anything the LLM wrote.
- **Errors** are RFC 9457 `application/problem+json` with a stable `code`, never a raw stack trace.
- Full threat/mitigation table and the production follow-ups not built for this MVP: [08-security](docs/08-security.md).

## Endpoints

| Method | Path | Purpose | Auth |
|---|---|---|---|
| POST | `/api/auth/register` | Create org + admin user, return JWT | Public |
| POST | `/api/auth/login` | Return JWT | Public |
| GET | `/api/me` | Current user + org name | JWT |
| POST | `/api/documents` | Upload a PDF (multipart), returns 202 | JWT |
| GET | `/api/documents` | List documents + limit usage | JWT |
| GET | `/api/documents/{id}` | One document's status/details | JWT |
| DELETE | `/api/documents/{id}` | Delete document + chunks + file | JWT |
| POST | `/api/documents/{id}/reprocess` | Retry a `FAILED` (or re-run a `READY`) document | JWT |
| GET | `/api/assistant` | Assistant config + URL (creates the row on first call) | JWT |
| PATCH | `/api/assistant` | Update display name / welcome text / demo mode | JWT |
| POST | `/api/assistant/regenerate-token` | New token; old one invalid at once | JWT |
| GET | `/api/assistant/embed-code` | iframe embed snippet | JWT |
| GET | `/api/usage` | Question counts by outcome, last N days | JWT |
| GET | `/api/public/assistant/{token}` | Display name + welcome text for the widget | Token (path) |
| POST | `/api/ask` | Answer a visitor question | Token |
| GET | `/a/{token}` | Chat page (static HTML/JS) | Token (path) |
| GET | `/api/info`, `/actuator/health` | Build info, health | Public |

Full examples and the error-code table: [07-api](docs/07-api.md).

## Tech stack

| Area | Choice |
|---|---|
| Language / framework | Java 25 · Spring Boot 4.1.x · Spring AI 2.0.x · Maven (single module) |
| Security | Spring Security 7 · JWT (HS256) · BCrypt |
| Data | PostgreSQL 17 + pgvector (`vector(768)`, HNSW) · one schema · Flyway |
| LLM / embeddings | Ollama: `qwen3:8b` (chat), `nomic-embed-text` (768 dims) — free and local |
| System 1 | Laya via `laya-serve` (`POST /v1/systemone`) |
| PDF | Apache PDFBox 3 |
| Frontend | React 19 (Vite) dashboard · vanilla-JS chat widget |
| Run | Docker Compose: Postgres, Ollama, Laya, the app — no Kafka, Eureka or Config Server |

## Known limitations

Deliberately out of scope for this build, not oversights:

- **OCR / scanned PDFs**: a PDF with no extractable text is detected and rejected with a clear error
  (`PDF_NO_TEXT`), not run through OCR.
- **Images, charts and tables inside PDFs**: only text is extracted; a chart or a table's visual layout isn't
  understood, just whatever text PDFBox can pull from it.
- **Replacing an uploaded document in place**: there's no "replace" endpoint — delete the document and upload a
  new one.
- **Row-level security (RLS)**: tenant isolation is enforced in application code (every query filtered by
  `organization_id`, proven by `scripts/isolation-check.ps1`), not by Postgres RLS policies.
- **Automated tests**: none were written (`src/test` holds only the default Spring Boot smoke test). Verification
  was manual and scripted instead — `scripts/isolation-check.ps1` for tenant isolation, live spot-checks of
  `sample-data/questions.json` against a running instance, and a live similarity-score measurement for the
  retrieval floor. See [09-testing](docs/09-testing.md) for the test plan this would ideally follow, and
  [docs/STATUS-AND-RUNBOOK.md](docs/STATUS-AND-RUNBOOK.md) for what was actually run.
- No refresh tokens, email verification, login rate limiting, or per-org allowed embed domains — see
  [08-security](docs/08-security.md#production-follow-ups-readme-known-limitations) for the full production
  follow-up list.

## Documentation

| Doc | Contents |
|---|---|
| [01 Requirements](docs/01-requirements.md) | FR/NFR with IDs, MoSCoW, acceptance criteria, traceability |
| [02 Architecture](docs/02-architecture.md) | Modules, responsibilities, data ownership, communication |
| [03 Multi-tenancy](docs/03-multi-tenancy.md) | Tenant resolution, enforcement layers, pitfalls |
| [04 Knowledge base & RAG](docs/04-knowledge-rag.md) | Ingestion, chunking, embeddings, retrieval, grounding |
| [05 AI decision pipeline](docs/05-ai-decision-pipeline.md) | LLM + System 1 + combiner, decision types, scholarship example |
| [06 Database](docs/06-database.md) | Entities, ER diagram, indexes |
| [07 API](docs/07-api.md) | Endpoints, examples, error codes |
| [08 Security](docs/08-security.md) | Threats and mitigations |
| [09 Testing](docs/09-testing.md) | Test layers, isolation scenarios, the 12 test questions |
| [10 Deployment](docs/10-deployment.md) | Docker Compose, configuration, hardware |
| [Progress checklist](docs/PROGRESS.md) | Original milestone plan, and how it maps to what was actually built |
| [Status & runbook](docs/STATUS-AND-RUNBOOK.md) | Live build status: what's done, what's tested, how to re-verify it |
| [Assessment plan (.docx)](docs/DecisionDesk-Assessment-Plan.docx) | The approved plan these docs are derived from |

Diagram sources (Mermaid): [docs/diagrams](docs/diagrams).

## Architecture decisions

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-microservices.md) | Lean microservices behind one gateway — superseded by 0007 |
| [0002](docs/adr/0002-pgvector.md) | PostgreSQL + pgvector as the only datastore |
| [0003](docs/adr/0003-tenancy-shared-tables.md) | Shared tables with `organization_id` |
| [0004](docs/adr/0004-system1-laya.md) | Laya as the System 1 decision model |
| [0005](docs/adr/0005-local-ollama-models.md) | Free local models on Ollama |
| [0006](docs/adr/0006-no-message-broker.md) | No message broker in the MVP |
| [0007](docs/adr/0007-single-module-app.md) | Collapse to a single Spring Boot module (the fallback 0001 reserved, taken) |

## Labels used in the docs

| Label | Meaning |
|---|---|
| **[E]** Explicit | Stated in the assignment brief (`[E §3]` = section 3) |
| **[I]** Inferred | Not stated, but needed for an explicit requirement to work |
| **[R]** Recommended | Our suggestion; can be cut if time runs short |
| **[C]** Constraint | Locked project decision, not from the brief |

## Branching

All development happens on the `dev` branch.
