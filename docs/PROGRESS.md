# DecisionDesk — Progress checklist

Single place to track where development stands. Every task has an ID (`M3.4`) so work can resume from an exact point.

**Status note (2026-12-06):** the milestones below were written for the four-services-plus-gateway plan. The
project took the Modulith fallback ADR-0001 reserved — one Spring Boot module instead of five deployables — and
built it directly, feature by feature, rather than ticking these specific sub-tasks in order; see
[ADR-0007](adr/0007-single-module-app.md). The **stage table's status column** below reflects what's actually
done, by function, not a literal walk through every checkbox — ticking 80-odd boxes that assume a multi-module
build that was never built would misrepresent the history more than it would clarify it. For day-to-day status,
[docs/STATUS-AND-RUNBOOK.md](STATUS-AND-RUNBOOK.md) is the live tracker (what's built, what's tested, what's
left); this file stays as the original milestone plan for comparison.

## How to resume

Tell Claude, in a session opened on `E:\DecisionDesk` (branch `dev`):

> Continue DecisionDesk from **M3.4**. Read `docs/PROGRESS.md` first.

Claude then reads this file, the docs linked from that milestone, and `git log`, and continues from the first unticked task. Paste the output of anything you ran yourself in the same message.

**Update rules:** tick a task when it is merged to `dev`; when a milestone's Definition of Done is met, update the stage table and the "Current status" block; commit as `chore(progress): complete M3.4` (or `… M3`).

## Current status

| | |
|---|---|
| **Current stage** | Packaging (README, Docker Compose, docs) — functionally, M0–M9 are done |
| **Next task** | P8 — wire the built React dashboard into `src/main/resources/static/` once rebuilt |
| **Last completed** | P7 — root `Dockerfile` + `docker-compose.yml` for the full stack (2026-12-06) |
| **Branch** | `dev` |
| **Blockers** | P8 needs a fresh `npm run build` in `DecisionDesk_FE` (stale `dist/`, two commits behind) |
| **Last updated** | 2026-12-06 |

## Stages

| ID | Stage | Status | Plan slot |
|---|---|---|---|
| S0 | Dev environment and repo | Done | — |
| D | Documentation and design | Done | — |
| M0 | Environment and spikes (System 1, Ollama, versions) | **Done** (as a single-module go/no-go, not multi-module) | Day 1, first 2 h |
| M1 | Project setup: single module, Compose, common | **Done**, single-module instead of multi-module | Day 1 |
| M2 | Auth and organization | **Done** | Day 1 |
| M3 | Knowledge base and PDF upload | **Done** | Day 1 |
| M4 | PDF processing and embeddings | **Done** | Day 2 |
| M5 | RAG retrieval and grounding | **Done**; similarity floor calibrated in P11 (STATUS-AND-RUNBOOK.md §1.9) | Day 2 |
| M6 | Assistant, token, embed, chat widget, usage | **Done** | Day 2 |
| M7 | System 1 decision pipeline + LLM plan | **Done** (in-process, no separate `decision-service`) | Day 3 |
| M8 | Decision types, combiner, trace | **Done**; trace gated to demo mode in P3 (STATUS-AND-RUNBOOK.md §1.8) | Day 3 |
| M9 | Tests, security, test data, Compose polish | **Done**: isolation script (P2), sample data (P1), Docker Compose (P7) | Day 3 |
| M10 | Submission: README, eval results, demo video | **In progress**: README (P6) and docs (P9) done; demo video not done | Day 4 (half) |

Priority if time runs short (plan §14): cut hybrid search (vector only), Score type, RLS and the JS loader before anything in M7–M8.

---

## S0 — Dev environment and repo ✅

- [x] S0.1 Install JDK 25 (Oracle 25.0.5.1); `JAVA_HOME` + `PATH` set
- [x] S0.2 Install Maven 3.10.2; `MAVEN_HOME` + `PATH` set
- [x] S0.3 Clone repo to `E:\DecisionDesk`; check out `dev`
- [x] S0.4 Skeleton builds: `mvn clean verify` passes
- [x] S0.5 Repo git identity and GitHub sign-in set for pushing to `dev`

## D — Documentation and design ✅

- [x] D.1 Read the assessment plan (`docs/DecisionDesk-Assessment-Plan.docx`)
- [x] D.2 Docs 01–10 ([README](../README.md#documentation))
- [x] D.3 ADRs 0001–0006 ([docs/adr](adr/README.md))
- [x] D.4 7 Mermaid diagrams in `docs/diagrams`, embedded in the docs, rendering on GitHub
- [x] D.5 Committed and pushed to `dev`

## M0 — Environment and spikes

Goal: remove the biggest unknowns before writing services. Refs: [ADR-0004](adr/0004-system1-laya.md), [ADR-0005](adr/0005-local-ollama-models.md), [10-deployment](10-deployment.md#hardware-i).

- [ ] M0.1 Install Docker with GPU support — Windows: Docker Desktop (WSL2) + current NVIDIA driver; Linux: Docker Engine + NVIDIA Container Toolkit. Check: `docker run --rm --gpus all ubuntu nvidia-smi` lists the GPU
- [ ] M0.2 Install Node.js LTS (needed from M2)
- [x] M0.3 Spike scripts in `scripts/spike/` for Ollama and Laya — how to run: [scripts/spike/README.md](../scripts/spike/README.md)
- [ ] M0.4 Ollama spike — pull `qwen3:8b` and `nomic-embed-text`; confirm JSON-schema output with thinking off, 768-dim embeddings, tokens/second
- [ ] M0.5 Laya spike — run `laya-serve` in Docker; confirm the `/v1/systemone` fields for choice options and score levels, the health endpoint, the bind-address flag and checkpoint names
- [ ] M0.6 Label 20 decisions; measure Laya accuracy (root vs `laya-typed-decisions`); pick `SYSTEM1_MODEL`; note starting thresholds
- [ ] M0.7 Generate versions on start.spring.io: Boot 4.1.x + Spring AI 2.0.x + matching Spring Cloud + springdoc + Testcontainers
- [ ] M0.8 Go / no-go: microservices, or the Modulith fallback ([ADR-0001](adr/0001-microservices.md))

Done when:
- [ ] Spike results summarised in `docs/spike-notes.md` (model speeds, Laya fields, accuracy, versions)
- [ ] Any changed decision recorded in an ADR

## M1 — Project setup

Goal: every service starts healthy with one command. Refs: [02-architecture](02-architecture.md#code-layout-target), [10-deployment](10-deployment.md).

- [ ] M1.1 Maven multi-module parent `decisiondesk-parent` with Boot, Spring AI and Spring Cloud BOMs; Java 25
- [ ] M1.2 Modules: `common`, `api-gateway`, `identity-service`, `knowledge-service`, `assistant-service`, `decision-service`; move or remove the skeleton `src/`
- [ ] M1.3 `common`: ProblemDetail handler, `TenantContext`, JWT utils, `X-Internal-Key` filter
- [ ] M1.4 Each service: Actuator health, Flyway baseline, multi-stage Dockerfile (`eclipse-temurin:25-jre`, non-root)
- [ ] M1.5 `docker-compose.yml`: postgres (pgvector) + `docker/postgres/init.sh`, ollama + ollama-init, laya (`infra/laya/Dockerfile`), services, gateway
- [ ] M1.6 `.env.example` with every variable from 10-deployment; `.env` ignored
- [ ] M1.7 Gateway routes; `/internal/**` not routed
- [ ] M1.8 GitHub Actions: `mvn -B verify` on Java 25

Done when:
- [ ] `docker compose up` → every service `/actuator/health` = UP, Ollama uses the GPU
- [ ] Flyway migrations run per schema
- [ ] `mvn verify` green locally and in GitHub Actions

## M2 — Auth and organization

Refs: [07-api](07-api.md), [08-security](08-security.md), [03-multi-tenancy](03-multi-tenancy.md#how-the-tenant-is-resolved).

- [ ] M2.1 Flyway: `identity.organization`, `identity.app_user`
- [ ] M2.2 `POST /api/auth/register` (one transaction), `POST /api/auth/login`, `GET /api/me`
- [ ] M2.3 BCrypt; JWT issue (`sub`, `org_id`, `role`, `iss`, `exp` 1 h)
- [ ] M2.4 JWT validation as a resource server in every service + pre-check at the gateway
- [ ] M2.5 Two filter chains (admin = JWT, visitor = assistant token) in `common`
- [ ] M2.6 Error codes: `EMAIL_ALREADY_REGISTERED`, `AUTH_INVALID_CREDENTIALS`, `AUTH_TOKEN_INVALID`, `VALIDATION_FAILED`
- [ ] M2.7 Frontend: Vite + React app; register, login, dashboard shell with org name and logout
- [ ] M2.8 `AuthIT`

Done when:
- [ ] Register and log in from the dashboard; duplicate email, wrong password and expired JWT tested (FR-01–FR-03)

## M3 — Knowledge base and PDF upload

Refs: [04-knowledge-rag](04-knowledge-rag.md), [06-database](06-database.md).

- [ ] M3.1 Flyway: `knowledge.document` (checks, unique `(organization_id, sha256)`)
- [ ] M3.2 Upload validation: extension, MIME, magic bytes, ≤ 10 MB, PDFBox (encrypted, 1–20 pages, corrupt)
- [ ] M3.3 10-document limit under a per-org lock; duplicate check
- [ ] M3.4 `FileStoragePort` on the `pdf-files` volume (`{orgId}/{docId}.pdf`)
- [ ] M3.5 `GET /api/documents` (+ limits), `GET/PUT/DELETE /api/documents/{id}`; 404 for other orgs
- [ ] M3.6 Fixture PDFs: 21-page, encrypted, scanned, empty, renamed `.txt`, valid 3-page
- [ ] M3.7 Dashboard knowledge-base panel: upload, list, delete, "7 / 10 used", readable errors
- [ ] M3.8 `DocumentUploadIT`

Done when:
- [ ] Every upload error case has a test and a user-facing message (FR-05–FR-07)

## M4 — PDF processing and embeddings

Refs: [04-knowledge-rag](04-knowledge-rag.md#lifecycle-pdf-to-answer).

- [ ] M4.1 Async processing on a virtual-thread executor; status `PROCESSING` → `READY` / `FAILED`
- [ ] M4.2 Per-page extraction (`PDFTextStripper`), cleaning, scanned detection (`PDF_NO_TEXT`)
- [ ] M4.3 Chunker: ~500 tokens, ~80 overlap, never across pages; `ChunkerTest`
- [ ] M4.4 Embeddings via Spring AI + Ollama `nomic-embed-text`, `search_document: ` prefix, batches
- [ ] M4.5 Flyway: `knowledge.document_chunk` (`vector(768)`, generated `tsvector`), HNSW + GIN + btree indexes
- [ ] M4.6 Chunks + `READY` in one transaction; `POST /api/documents/{id}/reprocess`
- [ ] M4.7 On startup, mark stale `PROCESSING` documents `FAILED`
- [ ] M4.8 `DocumentProcessingIT` (3-page fixture → READY, correct page numbers)

Done when:
- [ ] Uploaded PDFs reach READY with chunk counts; failures show a reason (FR-08)

## M5 — RAG retrieval and grounding

Refs: [04-knowledge-rag](04-knowledge-rag.md#retrieval-sql-sketch), [03-multi-tenancy](03-multi-tenancy.md).

- [ ] M5.1 `POST /internal/retrieve`, vector-only, fixed `WHERE organization_id`, `search_query: ` prefix
- [ ] M5.2 `hnsw.ef_search` / `iterative_scan` settings
- [ ] M5.3 Calibrate the similarity floor for `nomic-embed-text`
- [ ] M5.4 Context builder with numbered, delimited sources; `num_ctx` 8192
- [ ] M5.5 Grounding prompt; answer JSON `{answer, citedSources, answerable}`; citations mapped in Java
- [ ] M5.6 "Not in the knowledge base" path without calling the answer LLM
- [ ] M5.7 `HybridSearchRepositoryIT`; isolation T5, T6
- [ ] M5.8 (Could) Hybrid full-text + RRF (FR-25)

Done when:
- [ ] Direct and procedural questions answered with correct page references; recall@6 recorded (FR-19, FR-20)

## M6 — Assistant, token, embed, chat widget, usage

Refs: [07-api](07-api.md), [08-security](08-security.md#response-headers-r).

- [ ] M6.1 Flyway: `assistant.assistant`, `assistant.question_log`
- [ ] M6.2 Lazy assistant creation on first `GET /api/assistant`; `PATCH /api/assistant`
- [ ] M6.3 Token: 32 random bytes, SHA-256 hash + AES-GCM ciphertext; `regenerate-token`
- [ ] M6.4 `GET /api/public/assistant/{token}`, `GET /api/assistant/embed-code`
- [ ] M6.5 `POST /api/ask` first version: token → org → retrieve → answer + references
- [ ] M6.6 Chat page `/a/{token}` (vanilla JS, `textContent` rendering) + `demo-site.html` with the iframe
- [ ] M6.7 `GET /api/usage` + dashboard usage panel
- [ ] M6.8 Gateway rate limit on `/api/ask`; frame and CSP headers
- [ ] M6.9 `AssistantTokenIT`, `UsageIT`; isolation T8, T11, T14

Done when:
- [ ] The assistant embedded in `demo-site.html` answers with references; old token fails after regenerate (FR-09–FR-13, FR-21)

## M7 — System 1 decision service + LLM plan

Refs: [05-ai-decision-pipeline](05-ai-decision-pipeline.md).

- [ ] M7.1 `decision-service`: `DecisionSpec` types, `POST /internal/decisions/evaluate`, validation (`DECISION_INVALID`)
- [ ] M7.2 `SystemOneHttpAdapter` (Laya by config; Boolean as a 2-option choice)
- [ ] M7.3 `RuleAdapter` for numeric comparisons
- [ ] M7.4 Parallel calls on virtual threads, per-call timeout, one retry; thresholds → `DECIDED` / `UNCERTAIN` / `UNKNOWN` / `FAILED`
- [ ] M7.5 `SystemOneAdapterTest` (WireMock), `DecisionServiceIT`
- [ ] M7.6 Understand prompt → `QuestionPlan` JSON (thinking off, temperature 0)
- [ ] M7.7 `QuestionPlanValidator` + one retry + fallback to plain RAG; `QuestionPlanValidatorTest`
- [ ] M7.8 Per-decision retrieval and compact state builder (best 1–3 sentences, ~250 tokens)
- [ ] M7.9 Classification on System 1, in parallel with the understand call

Done when:
- [ ] The scholarship question (Q4) produces correct per-decision results; Laya accuracy on the labelled set recorded

## M8 — Decision types, combiner, trace

Refs: [05-ai-decision-pipeline](05-ai-decision-pipeline.md#5-combine-java).

- [ ] M8.1 Boolean, Choice, Score, Classification end to end
- [ ] M8.2 `CombinationEngine` (three-valued logic, confidence rules, verdicts); `CombinationEngineTest`
- [ ] M8.3 Routing by question type
- [ ] M8.4 Sufficiency check (System 1 Boolean) on direct/procedural/comparison paths (FR-28)
- [ ] M8.5 Explain call with the fixed verdict; contradiction check; `NEEDS_REVIEW` mapping
- [ ] M8.6 Flyway: `assistant.decision_trace`; persist traces
- [ ] M8.7 Trace panel in the widget (demo mode, `includeTrace`)
- [ ] M8.8 `AskFlowIT` with stubbed Ollama + Laya

Done when:
- [ ] Q3–Q7, Q10, Q11 work end to end with visible traces; ≥ 2 multi-condition and 1 multi-decision question pass (FR-14–FR-18, FR-22)

## M9 — Tests, security, test data, Compose polish

Refs: [09-testing](09-testing.md), [08-security](08-security.md).

- [ ] M9.1 `TenantIsolationIT` T1–T15
- [ ] M9.2 `ErrorHandlingIT` (every error code in 07-api)
- [ ] M9.3 Security headers, CORS, login rate limit; secrets scan (gitleaks)
- [ ] M9.4 Test PDFs: Riverside (3) and Northwind (3), with overlapping topics and different numbers
- [ ] M9.5 `test-data/questions.json` (Q1–Q12) + seed script (registers orgs, uploads, prints URLs)
- [ ] M9.6 `LiveEvaluationIT` → `docs/eval-results.md`
- [ ] M9.7 (Could) RLS (FR-26), JS loader embed (FR-27)

Done when:
- [ ] Fresh clone → `.env` → `docker compose up` → seed script → working demo in under 10 minutes (plus the model download)

## M10 — Submission

Refs: plan §15–§18.

- [ ] M10.1 README: real setup steps, architecture, KB processing, AI architecture rationale, security, endpoints, known limitations, eval results
- [ ] M10.2 Update docs and ADRs wherever the implementation changed them
- [ ] M10.3 Final check: no secrets in git, `.env.example` complete, all tests green
- [ ] M10.4 Demo video, 8–15 min: product walkthrough, architecture, AI decision flow on a multi-decision question, two-org isolation
- [ ] M10.5 Merge `dev` → `main` (owner's call) and submit

## Open items

| Item | Where it gets settled |
|---|---|
| Laya request fields, health endpoint, checkpoint | M0.5 |
| Similarity floor for `nomic-embed-text` | M5.3 |
| Confidence thresholds after Laya recalibration | M0.6, M7.4 |
| Questions for the company | [01-requirements](01-requirements.md#open-questions-for-the-company-plan-159) |
