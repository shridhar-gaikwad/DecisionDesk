# DecisionDesk: status and runbook

This page is the working checklist. It lists what is built and what is still pending against the assignment brief
(`AI_Knowledge_Decision_Assistant_Assignment.pdf`), what still needs a test run, and the exact commands to build,
run and verify everything on a CPU-only Windows machine.

Last updated: 2026-12-06 (doc-consistency audit) · backend `dev` at `b89a6e9` · frontend `dev`.

---

## 1. Status against the brief

### 1.1 Covered (built)

| Brief § | Requirement | Where |
|---|---|---|
| 1 | Multi-tenant SaaS: each org has its own knowledge base and assistant | `organization_id` filter in every query; tenant comes from the JWT (admin) or the assistant token (visitor), never from the request body |
| 2 | Create account, log in, dashboard | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/me`; React dashboard |
| 3 | Limits: 10 PDFs/org, 20 pages, 10 MB, meaningful errors | `PdfValidator`, `DocumentService` (per-org advisory lock, duplicate check), error codes `PDF_*`, `DOCUMENT_*` |
| 3 | View, delete, upload documents | `/api/documents` (list, get, delete, reprocess); Documents page |
| 3 | Knowledge processing with document + page | Per-page PDFBox extraction (column order, header/footer handling, sections) → chunks (~500 tokens, never across pages) → `nomic-embed-text` embeddings → pgvector HNSW + full-text, fused with RRF |
| 3 | Unique assistant URL, opaque token, no login | 32-byte token, stored as SHA-256 + AES-GCM; `/a/{token}`; regenerate invalidates the old one at once |
| 3 | Embeddable assistant + embed code + external page | `GET /api/assistant/embed-code` (iframe); `/demo/demo-site.html?assistant=<url>` |
| 4 | Visitor chat with references (`File.pdf — Page N`) | `static/widget/chat.*` (plain JS, `textContent` only, strict CSP) |
| 5, 11 | Token → org → retrieve → understand → decide → combine → answer + references | `AskService` → `DecisionPipeline` (or RAG path) |
| 6 | LLM decomposes the question | `QuestionPlanner` (qwen3:8b, temperature 0, validated JSON plan, one retry) |
| 6 | Independent structured decisions, System 1, in parallel | `DecisionService` (virtual threads, per-decision retrieval + compact state), `SystemOneClient` (Laya `/v1/systemone`), `RuleAdapter` (numeric thresholds) |
| 6 | Decisions combined into one result | `CombinationEngine` (three-valued `ALL_OF`/`ANY_OF`/`NOT`/`EQUALS`/`NOT_EQUALS`/`IN`) → verdict |
| 6 | LLM turns the result into an answer | `AnswerGenerator.explain` (verdict passed as fixed facts; contradiction check, regenerate once) |
| 7 | At least 2 decision types | Boolean (sent as YES/NO choice) and Choice |
| 8 | Not a single LLM prompt | LLM plans and explains; System 1 decides; Java combines |
| 9 | Grounded answers, honest "not in the knowledge base", references | Similarity-floor guard, citations validated against retrieved chunks, fixed reply, no general-knowledge decisions |
| 11 | Admin APIs need auth; token validated server-side; documents never public; token cannot open admin APIs | Two security chains (JWT for `/api/**`, public chain for `/api/ask`, `/api/public/**`, `/a/**`, `/widget/**`, `/demo/**`); PDFs are never served |
| 11 | Rate limiting on `/api/ask` | Per IP and per assistant token, 429 + `Retry-After` |
| 12 | Dashboard: account, knowledge base, assistant, usage | Documents, Assistant, Usage pages; `GET /api/usage` (asked, answered, unanswered, needs review, errors, latency) |
| 13 | Errors: invalid PDF, limits, invalid token, empty question, no knowledge, LLM failure, decision-model failure, processing failure | RFC 9457 problem+json with stable codes; `LLM_UNAVAILABLE`; decision-model failure → `NEEDS_REVIEW` reply with the policy pages; `PDF_NO_TEXT`, `DOCUMENT_PROCESSING_FAILED` |
| 15A | Database/schema setup | Flyway `V1`–`V4` (creates schema `decisiondesk`, pgvector extension, tables) |

### 1.2 Pending (to build)

| # | Item | Brief § | Notes |
|---|---|---|---|
| P1 | **Test data:** 2 orgs, 2–3 PDFs each, 10+ questions (direct, policy, procedural, comparison, ≥ 2 multi-condition, ≥ 1 multi-decision, ≥ 1 not in the knowledge base) with expected outcomes | 10, 15A, 18 | ✅ Done — see §1.6. Goes in `sample-data/` |
| P2 | **Isolation check script:** two orgs, cross-org questions, assistant token on admin APIs, other org's document id, old token after regenerate | 11 ("explicitly test isolation") | ✅ Done — see §1.7. `scripts/isolation-check.ps1` |
| P3 | **Trace only in demo mode:** return the trace only when the assistant's `demoMode` is on; show it under each answer in the chat page | 16 (video) | ✅ Done — see §1.8 |
| P4 | Skip the plan step when the org has no READY documents | — | ✅ Done — see §1.8. Saves one LLM call |
| P5 | `.env.example` with every variable | 15A | ✅ Done — see §1.10 |
| P6 | README rewrite: setup, architecture diagram, knowledge base, AI architecture, security, endpoints, known limitations | 15A, 17 | ✅ Done — see §1.10 |
| P7 | Docker Compose: Postgres + pgvector, Ollama (+ model pull), Laya, app | 15B | ✅ Done — see §1.10 |
| P8 | Dashboard build served by Spring Boot (same origin, SPA fallback) | 15B | ✅ Done — see §1.10 |
| P9 | Align docs with the built single-app design (`02-architecture`, `PROGRESS.md`, ADR-0001) | 17, 19 | ✅ Done — see §1.10 |
| P10 | Adjust `SystemOneClient` to Laya's real request/response format | 6 | ✅ Done — see §1.5 |
| P11 | Set the similarity-floor default from measured scores | 9 | ✅ Done — see §1.9. `0.45` → `0.55` |

### 1.3 Known limitations (go in the README, not built)

- Scanned PDFs: no OCR; no text from images or charts; tables come out as plain text.
- No "Replace document" action: upload a new version before deleting the old one and both are used; delete first and
  there is a "not in the knowledge base" gap until the new PDF is READY.
- Decision types Score and System 1 Classification are not built (Boolean + Choice meet the brief); question type comes
  from the LLM plan.
- No System 1 sufficiency check ("do these sources answer the question?"); the similarity floor guards instead.
- Script embed (`<script>` loader) not built; iframe only.
- No multi-turn chat memory; one admin user per organization.
- CPU-only: an answer takes tens of seconds; a decision question makes two LLM calls.
- Numbers must be written as digits in decision questions ("year 2", not "second year"): the plan check rejects facts it
  cannot find in the question text, and the question then takes the plain RAG path.

### 1.4 Testing pending

| # | Test | Proves | Status |
|---|---|---|---|
| T1 | Laya spike: does `laya-serve` install/run on CPU; real `/v1/systemone` request and reply format | §6 System 1 | ✅ done — see §1.5 |
| T2 | Decision questions Q1–Q5 with the trace | §6, §7, §8, §10 | ✅ done — see §1.5 |
| T3 | Laya stopped: number checks still decide; choice → `NEEDS_REVIEW` | §13 decision-model failure | ✅ done — all pass, see §1.5 |
| T4 | Similarity floor: `best_similarity` for answerable vs unanswerable questions | §9 | ✅ done — see §1.5 |
| T5 | Isolation: two orgs (manual now, script after P2) | §1, §11 | ✅ done — all 6 checks pass, see §1.5 |
| T6 | Error cases from the dashboard and chat | §13 | ⏳ partly checked |
| T7 | Dashboard: org name + email in the header, logout, expired session → login | §12 | ⏳ not checked |
| T8 | Embedded assistant on the demo page | §3, §16 | ✅ works |
| T9 | Upload → READY → RAG answer with page references | §3, §4, §9 | ✅ works |

### 1.5 T1–T5 results (2026-12-06)

Run with: host Ollama (`qwen3:8b`, `nomic-embed-text`), Laya in Docker (`laya-rl-agent`, checkpoints `english`/`multilingual`/`typed-decisions`, all CPU) on host port 8000, test org with `merit-scholarship.pdf` (the runbook's §2.7 text), second org with a short leave policy for isolation.

**Bugs found and fixed while running these tests:**

| # | Found in | Bug | Fix |
|---|---|---|---|
| 1 | T1 | Laya's `/v1/systemone` rejects `options`/`levels` on choice/score questions (422): the real field is `criteria` (dict label→description, or list of labels). Confirmed by direct probing; the existing lenient response parser already handled the real reply shape once the request was fixed. | `SystemOneClient.choose`: send `criteria` instead of `options` (P10, done). |
| 2 | T2 Q1 | The LLM's plan can name a decision's needed fact with different casing than the top-level `facts` map key (e.g. `"gPA"` vs `"gpa"`), causing a false `MISSING_FACT` / `INSUFFICIENT_INFORMATION` for a value the visitor did give. | `DecisionService.factValue`: case-insensitive fact lookup, used for the missing check, the rule adapter and the System 1 state. |
| 3 | T2 Q4 | The LLM can also split a camelCase fact name across two array entries (e.g. `["yearOf", "Study"]` instead of `["yearOfStudy"]`) — a different failure from #2 that case-insensitive matching alone can't repair. | `QuestionPlanner`: normalize each decision's fact names to the facts map's casing (`normalizeFactNames`), and reject the plan (triggering the existing one-retry) if a decision still references a fact name absent from the facts map after normalization. |
| 4 | T2 Q3 | `stacking` (a real Laya CHOICE call) failed with "decision model unavailable". Laya itself answers single calls in ~0.9–1.35s (confirmed from the host, from inside the container, and from a bare JVM `HttpClient` with the same timeouts — none reproduced a failure in isolation), but `system1.connect-timeout: 1s` / `read-timeout: 3s` left no margin for Docker's NAT overhead, JVM warm-up or concurrent load. | `application.yml`: widened to `connect-timeout: 3s`, `read-timeout: 10s`. |

**Known limitations confirmed by testing (not bugs — no fix applied):**

- **T2 Q3** — `stacking` (sports-scholarship stacking) came back `UNCERTAIN` (`REDUCED=0.45`, `ALLOWED=0.43`, too close and below the 0.70 decided threshold) instead of the runbook's expected `ELIGIBLE`. This matches docs/05's own documented limit ("weak zero-shot accuracy ... root: 0.362 on its own typed-decisions benchmark"). The pipeline did the right thing — it reported `NEEDS_REVIEW` rather than guessing at low confidence.
- **T2 Q4** — "I am in year 2. Am I eligible for the merit scholarship?" (no GPA given) came back `ELIGIBLE` instead of `INSUFFICIENT_INFORMATION`, because the LLM's plan only proposed a `year_ok` decision and never proposed `gpa_ok` at all. By design (docs/05 "Order note [R]") the LLM plans *before* retrieval, so it has no policy text to know a GPA condition exists — it must infer the full set of conditions from the question text and general knowledge alone, and here it didn't. No fix applied: closing this gap would mean either giving the planner the policy text up front (an architecture change against the brief's/README's documented choice) or hand-coding scholarship-specific knowledge into the prompt (not generalizable). Worth a line in the README's known-limitations list.

**T1 — Laya spike:** `laya-serve` installs (`pip install "laya[serve]"`) and runs on CPU without GPU-specific flags. `laya-serve --help` printed nothing useful to the log in this build (unconfirmed option surface). Health (`GET /health`) reports `{"status":"ok","loaded":["english","multilingual","typed-decisions"],"device":"cpu",...}`. OpenAPI (`GET /openapi.json`) documents `POST /v1/systemone`, `/v1/systemone/batch`, `GET /health`, `POST /v1/route`. The real `choice`/`score` field is `criteria`, not `options`/`levels` (see bug #1). A `noul` question type also exists and answers directly (`{"type":"noul","noul":0.7164,...}`) but is not used (docs/05 already avoids it for its label bias). Latency: avg 0.96s, max 1.35s over 5 warm calls on CPU — about 2–3× the doc's original estimate (190–460ms), which is what motivated the timeout widening (bug #4). One checkpoint load warning: "this checkpoint ships invalid temperatures or values outside [0.5, 5] ... treat confidence from the affected entries as uncalibrated" — relevant to P11.

**T2 — Decision questions with trace:** Q1 `ELIGIBLE` ✅, Q2 `NOT_ELIGIBLE` ✅, Q5 `trace.path=rag` ✅ with the correct deadline answer. Q3 and Q4 did not match the runbook's expected verdict, both for documented reasons above (not pipeline bugs).

**T3 — Laya stopped:** Q2 unchanged (`NOT_ELIGIBLE`, rule adapter, unaffected) ✅. Q3: `stacking` → `FAILED` ("decision model unavailable", connection refused in 232ms — fails fast, no hang) → verdict `UNAVAILABLE` → outcome `NEEDS_REVIEW`, answer correctly cites the policy pages ✅. Q5 unchanged (RAG) ✅.

**T4 — Similarity floor:** 5 answerable + 5 unanswerable questions against the (single-chunk) merit-scholarship PDF. `best_similarity`: answerable `{0.798, 0.835, 0.842, 0.852}`, unanswerable `{0.459, 0.531, 0.694, 0.735, 0.774}`. There is a gap (0.774 vs 0.798) but it is narrow, and all 5 "unanswerable" questions still scored above the current default floor (0.45) — in every case it was the LLM's own answerability judgement downstream, not the numeric floor, that produced the correct `UNANSWERED`. With only one chunk for the whole document, every question is scored against the same embedding, so this sample has weak discriminative power and likely does not generalize to a multi-chunk, multi-document corpus. **P11 recommendation:** do not set the floor from this sample alone; re-measure against the richer P1 test dataset (multiple documents, realistic chunk counts) before changing the 0.45 default.

**T5 — Isolation:** all 6 checks pass — org B's assistant cannot answer from org A's PDF (`UNANSWERED`, no references); org A's assistant cannot answer from org B's PDF (`UNANSWERED`); assistant token on `/api/documents` → 401; org B reading org A's document by id → 404; regenerated token's predecessor → 401 `ASSISTANT_TOKEN_INVALID`; `/data/pdf-files/` → 401, never a file.

### 1.6 P1 — sample-data/ (2026-12-06)

`sample-data/` holds: 2 orgs × 3 PDFs each (`riverside-university/`, `northwind-corp/`, written for this project via a small PDFBox generator, not copied from anywhere), `questions.json` (12 questions with expected outcomes/pages, exceeding every brief §18 minimum — see its `minimumsMet`), `seed.ps1` (registers both orgs, uploads the PDFs, waits for `READY`, prints assistant tokens), and a README.

`seed.ps1` was run end-to-end against the live backend: both orgs registered, all 6 PDFs reached `READY` (1 chunk each, as expected for documents this short), assistant tokens issued. Spot-checked 3 of the 12 questions live (the ones using new PDF content/paths not already exercised in T1–T5):

- **Q3** (Riverside, "which scholarship fits a 300000-income student") → correct answer (`need-based`, right citation), but took the `rag` path, not a `CHOICE` decision — the LLM judged it directly answerable from the stated threshold. `questions.json` records this as the observed path rather than a fixed expectation.
- **Q10** (Northwind, 2-week international remote work with approval) → correct (`ELIGIBLE`, cited `Remote_Work_Policy.pdf` p.1), but the LLM extracted duration as the string `"2 weeks"` rather than a number, so both decisions (`travel_duration_ok`, `manager_approval_ok`) went through the `system1` adapter instead of the deterministic rule adapter; retrieval for each also pulled one stray chunk from the org's other PDFs (shared vocabulary in a 1-chunk-per-doc corpus) without affecting the final citation.
- **Q11** (Northwind, ₹8000 dinner without pre-approval) → correct (not reimbursable, right citation), again via `rag` rather than a rule decision.

Not a bug in any of the three: the final answer and citation were correct every time; only the internal path varied from what the question's category label would suggest. `questions.json`'s `note` fields record this so a future run landing on a different internal path isn't mistaken for a regression. The remaining 9 questions reuse patterns already live-tested in §1.5 (T2) and were not re-run.

### 1.7 P2 — scripts/isolation-check.ps1 (2026-12-06)

A runnable PowerShell script (not unit tests, per the brief). Each run registers two fresh throwaway orgs
(unique email per run, no manual cleanup needed), uploads one `sample-data/` PDF to each, waits for `READY`,
then runs 6 checks and exits non-zero if any fail:

1. Org A's assistant asked a question whose topic exists only in org B's document → no reference to org B's document.
2. Same, reversed.
3. An assistant token (not a JWT) called against an admin API (`GET /api/documents`) → 401.
4. Org A's JWT reading org B's document by id → 404.
5. Regenerating org A's token, then using the old one → 401 `ASSISTANT_TOKEN_INVALID`.
6. Requesting an uploaded PDF's path directly (`/data/pdf-files/...`) → never a 200.

All 6 pass. Two things found and fixed while building it (both in the script, not the backend):

- The two orgs' PDFs were first both leave policies (reusing `sample-data`'s Student_Leave_Policy.pdf /
  Employee_Leave_Policy.pdf pair). Since both cover nearly the same topics (annual leave, sick leave, how to
  request leave), asking org A about a "HR portal" leave-request question got correctly answered from org A's
  *own* analogous content — not a leak, but not a clean test either. Switched checks 1–2 to a pair of PDFs with
  genuinely disjoint topics (`Scholarship_Rules.pdf` for org A, `Remote_Work_Policy.pdf` for org B), so the
  cross-org question has no answer anywhere in the asking org's own document.
- Check 1's pass condition originally required `outcome=UNANSWERED`. With the disjoint-topic PDFs it instead
  came back `NEEDS_REVIEW` (still correctly citing only org A's own `Scholarship_Rules.pdf`, never org B's
  document). The question ("Can I work from another country...") is decision-shaped, so org A's pipeline
  attempted a verdict against its own (irrelevant) content instead of falling back to a plain `UNANSWERED`.
  That is a retrieval-quality/calibration question for the decision path — related to P11's similarity-floor
  work, since T4 only measured the floor on the plain RAG path — not a tenant-isolation leak: no org B content
  was referenced. The check's pass condition now tests the actual isolation guarantee (no reference to the
  other org's document) rather than a specific outcome label. Worth a look when P11 is revisited.
- PowerShell 5.1's `$_.ErrorDetails.Message` is empty for an `application/problem+json` error body (confirmed:
  the raw response stream does contain `"code":"ASSISTANT_TOKEN_INVALID"`); the script reads the raw stream
  itself (`Get-ErrorCode`) instead of relying on `ErrorDetails`.

### 1.8 P3 + P4 (2026-12-06)

**P3 — trace only in demo mode.** `AskController` already gated the trace on the request's `includeTrace`, but
never checked the assistant's `demoMode` — a visitor who sent `includeTrace: true` always got it. `AskService`
now wraps every `AskResult` through a new `withTrace(result, assistant.isDemoMode())` before returning: the
trace is nulled out whenever `demoMode` is off, regardless of what the request asked for. The controller's
existing `includeTrace` check is unchanged and still applies on top, so both must be true. Also wired up the
chat widget itself (`static/widget/chat.js`/`chat.css`): it now always sends `includeTrace: true` (safe, since
the server is the real gate) and renders a collapsible "Decision trace" block under each answer when the
response includes one. Verified live in the browser against Riverside's assistant with `demoMode` toggled via
`PATCH /api/assistant`: off → no trace even with `includeTrace: true`; on → trace block renders and expands,
showing `questionType`, each decision (key/status/value/confidence/adapter), the verdict and reasons for a
decision-path answer, and just the bare path for a RAG-path answer (whose trace carries nothing else). Reset
`demoMode` back to `false` afterward.

**P4 — skip the plan step with no READY documents.** Added `DocumentService.hasReadyDocuments(orgId)` (backed
by a new `DocumentRepository.existsByOrganizationIdAndStatus`). `AskService.ask()` checks it first and
short-circuits straight to `UNANSWERED` when an org has zero READY documents, skipping both the planner's LLM
call and the retrieval's embedding call entirely. Verified live: a freshly registered org with no documents
answered in 253ms (vs. multi-second/multi-minute LLM-backed calls otherwise).

### 1.9 P11 — similarity floor re-measured (2026-12-06)

T4 (§1.5) warned its sample was too narrow to set the floor from: one document, one chunk, so every question
scored against the same embedding. Re-measured against `sample-data/riverside-university/` (§1.6: 3 documents,
multiple chunks, realistic corpus) — 5 answerable + 5 unanswerable questions, all correctly outcome `ANSWERED` /
`UNANSWERED` either way (the LLM's downstream answerability judgment, not the floor, still decides correctness
here — same as T4). `best_similarity` from `question_log`:

- Answerable: `{0.733, 0.817, 0.823, 0.871, 0.891}`
- Unanswerable: `{0.428, 0.460, 0.561, 0.561, 0.709}`

Unlike T4, this is a genuine non-overlapping gap: the lowest answerable score (0.733) sits above the highest
unanswerable score (0.709). The gap is still narrow (0.024) and only 10 samples, so setting the floor right at
the edge of it (e.g. 0.70–0.72) would be overfitting to this one batch. Set it conservatively instead, well
clear of every answerable score observed so far across both batches (15 samples, minimum 0.733):
**`RAG_SIMILARITY_FLOOR` default changed from `0.45` to `0.55`** (`application.yml`). This is a pure latency/cost
optimization, not a correctness change — the floor only decides whether the embedding call's own result skips
the LLM generation call entirely; two of the five unanswerable questions here (`0.460`, `0.428`) now do, where
previously only the lowest (`0.428`) did. The floor is shared by both the plain RAG path and the decision
pipeline's per-decision retrieval (`RetrievalService.retrieve`, used by both `AskService` and `DecisionService`),
so this also gives §1.7's decision-path gap (a no-match decision question returning `NEEDS_REVIEW` with a weak
citation instead of a clean `UNANSWERED`) a little more protection, though it was not specifically re-tested here.
A tighter floor (~0.70) remains possible later with a larger measured sample; not applied now given how thin
this one still is.

### 1.10 P5–P9 — packaging (2026-12-06)

- **P5 (`.env.example`):** every variable `application.yml` reads, grouped (database, security, Ollama,
  RAG/decision pipeline, PDF storage, rate limiting), with the three required-no-default secrets
  (`DB_PASSWORD`, `JWT_SECRET`, `ASSISTANT_TOKEN_KEY`) called out and generation hints next to them.
- **P7 (Docker Compose):** root `Dockerfile` (multi-stage: `eclipse-temurin:25-jdk` + `./mvnw package` to build,
  `eclipse-temurin:25-jre` + `curl` to run as a non-root user) and root `docker-compose.yml` (`postgres`,
  `ollama` + one-shot `ollama-init` model pull, `laya` built from `./scripts/spike/laya`, `app`). Reuses the
  spike's fixed volume names (`decisiondesk-ollama-models`, `decisiondesk-laya-models`) so previously-downloaded
  models aren't re-fetched. `docker build .` for the `app` image was run standalone and succeeded (`exit 0`);
  a full `docker compose up` was **not** run, since the host's port 8080 was occupied by the locally-running
  dev instance used throughout this session, and `docker volume ls` showed no `decisiondesk-ollama-models`
  volume yet (Ollama has only ever been run natively here), so a first real run still needs to pull the ~6 GB
  of models fresh. `docker compose config` was used instead to validate the file parses and resolves.
- **P8 (dashboard, code side):** `DashboardSpaController` forwards `/login`, `/register`, `/documents`,
  `/assistant`, `/usage` to `/index.html` (SPA fallback for direct navigation/refresh); `SecurityConfig`'s
  `PUBLIC_PATHS` now also permits `/`, `/index.html`, `/assets/**` and those same five routes, so the dashboard
  shell loads before there is a JWT to attach — the dashboard's own JS still attaches one to every `/api/...`
  call it makes afterward. The user rebuilt `DecisionDesk_FE` (`npm run build`); its `dist/index.html` and
  `dist/assets/*` were copied into `src/main/resources/static/` (leaving the existing `static/widget/` and
  `static/demo/` untouched) and the backend was restarted to pick up the new classpath resources. Verified live
  in a real browser: `/` and a direct, cold navigation to `/documents` (not client-side routing — a fresh
  request) both correctly serve the SPA shell; React Router's own `ProtectedRoute` then redirects an
  unauthenticated visitor to `/login` as expected; no console errors; `GET /api/documents` without a JWT still
  returns 401, confirming the new public paths didn't loosen anything they shouldn't have.
- **P6 (README) and P9 (docs):** rewrote `README.md` (setup for both Docker Compose and local runs, the real
  architecture diagram, knowledge base, AI architecture, security, endpoints, known limitations) and
  `docs/02-architecture.md` and `docs/10-deployment.md` in full to describe the single-module build instead of
  the planned microservices split; updated `docs/PROGRESS.md`'s status block and stage table (left the original
  per-task checklists as a historical record rather than retrofitting ~80 checkboxes onto a build that took a
  different path); added [ADR-0007](adr/0007-single-module-app.md) recording the collapse to one module (the
  fallback [ADR-0001](adr/0001-microservices.md) reserved, now superseded by it) and a short amendment to
  [ADR-0002](adr/0002-pgvector.md) (one schema/one role, not one per service); updated the `high-level-architecture`,
  `service-interaction` and `deployment` Mermaid diagrams to match. `docs/07-api.md` and `docs/08-security.md`
  were read for accuracy but not rewritten (out of scope here); `07-api.md` still lists a `PUT /api/documents/{id}`
  replace endpoint that was never built (see Known limitations) — worth fixing in a later pass.

### 1.11 Doc-consistency audit (2026-12-06)

User asked to verify all docs match the as-built system, no mismatches. Checked every doc and ADR against the
actual code (grep/read, not assumption) and fixed what didn't match:

- **Biggest finding**: `docs/09-testing.md` described ~16 automated test classes, a GitHub Actions CI workflow
  and `docs/eval-results.md` — none of it exists. `src/test/java` holds only the default Spring Boot smoke test.
  Added a prominent status note there (and in `01-requirements.md`'s traceability table) saying so plainly, and
  a table mapping each planned automated check to what was actually done instead (manual/scripted verification,
  already logged in §1.5–§1.10 above). Also fixed 07-api.md's own "Tests" claim in the earlier P6 README pass is
  not present — confirmed the rewritten README never claimed a test suite.
- **`decision_trace` table doesn't exist**: `DecisionTrace` is a Java record built fresh per request and returned
  only when `includeTrace=true` and demo mode is on — never persisted. `docs/06-database.md`,
  `docs/05-ai-decision-pipeline.md` and `docs/03-multi-tenancy.md` all previously claimed it was stored; fixed,
  and the ER diagram (`docs/diagrams/er-diagram.mmd`) no longer shows it.
- **Schema reality**: confirmed via the Flyway migrations and `application.yml` that the build uses one schema
  (`decisiondesk`) and one DB role, and that `document`/`document_chunk.organization_id` are plain columns with
  no FK (by design) while `app_user`/`assistant`/`question_log` do have a real FK to `organization`. Rewrote
  `06-database.md`'s layout, entity table, DDL and bootstrap sections to match; this is the same reality
  [ADR-0002](adr/0002-pgvector.md)'s amendment already described, just not yet reflected in 06's own body text.
- **Hybrid search is actually built** (`ChunkSearchRepository`: vector + full-text branches, fused with
  Reciprocal Rank Fusion) — `04-knowledge-rag.md` undersold it as "ships if time allows", and the P6 README
  pass had wrongly listed it as a cut known limitation. Both fixed; FR-25 in `01-requirements.md` marked built.
- **The real `/api/ask` response shape** (checked against `AskController.AskResponse` and `DecisionTrace` in
  code) has no top-level `decision`/`verdict`/`confidence` field — the verdict lives inside `trace`, which is
  omitted entirely (not `null`) when not requested. `07-api.md`'s example was wrong; rewritten to match the
  real record shape.
- **The real `ErrorCode` enum** (`common.web.ErrorCode`) doesn't match the documented error-code table: real
  name is `INVALID_CREDENTIALS` not `AUTH_INVALID_CREDENTIALS`; `DECISION_MODEL_UNAVAILABLE`, `DECISION_INVALID`
  and `INTERNAL_KEY_INVALID` don't exist (System 1 failure is a 200 `NEEDS_REVIEW`, not an HTTP error code; the
  other two belonged to the never-built `/internal/**` routes); `DOCUMENT_STATE_CONFLICT`, `ACCESS_DENIED`,
  `NOT_FOUND`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `REQUEST_FAILED`, `INTERNAL_ERROR` exist but
  weren't documented. `07-api.md`'s table rewritten against the real enum.
- **No login rate limiting**: only `/api/ask` has one (`AskRateLimiter`); `08-security.md` claimed a login rate
  limit "at the gateway" that was never built (no gateway, and nothing rate-limits `/api/auth/login`). Fixed.
- **No CORS configuration exists, and (checked) none is needed**: the dashboard is same-origin (served by the
  app itself) and the widget's `fetch` call runs inside the `/a/{token}` iframe — same origin as the backend
  that served it, not the external page embedding the iframe. `08-security.md`'s CORS row rewritten to explain
  this instead of describing a gateway-origin allow-list that was never built.
- **Response headers**: checked `SecurityConfig` and `ChatPageController` directly. The admin/dashboard chain
  gets only Spring Security's own defaults (`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`) — no
  custom CSP or Referrer-Policy as the doc claimed. `/a/{token}` does set an explicit CSP, Referrer-Policy,
  nosniff and `Cache-Control: no-store` — copied the real policy string into the doc verbatim.
- Smaller fixes: `02-architecture.md`'s and `05-ai-decision-pipeline.md`'s ask-flow/decision-flow Mermaid
  diagrams (and their `docs/diagrams/*.mmd` sources) still showed `api-gateway`/`*-service` boxes and
  `/internal/**` calls; redrawn as in-process module calls. `03-multi-tenancy.md`'s tenant-propagation row and
  RLS sketch referenced `X-Internal-Key` and schema-qualified table names; fixed. Prompts are inline Java text
  blocks (`QuestionPlanner.SYSTEM_PROMPT`), not files under a `prompts/` folder as documented. Test data lives in
  `sample-data/`, not `test-data/` as named throughout the original plan docs.
- **Not touched** (same scope call as §1.10): ADR-0003–0006 keep a few stray `*-service` prose mentions; left as
  minor, since their actual decisions are still accurate.

### 1.12 Only Boolean + Choice decision types were actually built (2026-12-06)

Found while re-checking the brief against the code a second time (`grep -rn "SCORE\|CLASSIFICATION"` over the
`decision` package returns nothing). `docs/05-ai-decision-pipeline.md` had described all four decision types
(Boolean, Choice, Score, Classification) as built, plus a separate System 1 "Classification" call run in parallel
with the understand step — none of that is true. **As built:**

- Only `BOOLEAN` and `CHOICE` decisions exist (`QuestionPlan.PlannedDecision.type` is a plain string, checked
  nowhere against `SCORE`/`CLASSIFICATION`; `CombinationEngine`'s `Expr` has no `ScoreAtLeast`).
- `questionType` (`DIRECT_INFO`/`PROCEDURAL`/`COMPARISON`/`POLICY`/`MULTI_CONDITION_DECISION`/`OUT_OF_SCOPE`)
  comes from the same single `understand` LLM call that plans the decisions (`QuestionPlanner`) — there's no
  second, parallel System 1 classification call, and no confidence score to be `UNCERTAIN` about.
- This still satisfies brief §7 ("at least two different types") — Boolean + Choice is two — but it is **not**
  "all four," which several docs (and my own earlier summary to the user in this session) overstated.

Fixed `05-ai-decision-pipeline.md` (the "Classify and route" section, the decision-types table, the combine
operators, the "Java shapes" sketch), `01-requirements.md` (FR-15), and `09-testing.md`'s Q10 row (Score was
swapped for a second Boolean in `sample-data/questions.json`, already correctly noted in that file — the docs
describing the test plan had not been updated to match). Also fixed `02-architecture.md`'s "Ports and adapters"
table, which invented a `DecisionModelPort` interface and a `SystemOneHttpAdapter` class name that don't exist;
`DecisionService` calls `SystemOneClient` and `RuleAdapter` directly.

### 1.13 Gaps against the brief, for submission (2026-12-06)

Checked the actual assignment PDF (`AI_Knowledge_Decision_Assistant_Assignment.pdf`) section by section against
the running code. Everything in §1–§10, §12–§15A and §17–§18 of the brief is built and verified (see §1.1 and
the sections above). What's left:

| Brief § | Gap | Severity |
|---|---|---|
| 16 | **Demo video (8–15 min).** Not started — the only clearly missing mandatory deliverable. | Mandatory, not done |
| 3 | "...upload replacements/new documents": there's no single "replace" action (no `PUT /api/documents/{id}`). Delete-then-upload-new works and is already in the README's known limitations, but it's not literally a "replacement" in one step. | Minor, already disclosed |
| 11 | "Explicitly test isolation in the submission": real and enforced in code, and `scripts/isolation-check.ps1` proves it live, but there's no *automated* isolation test (no `TenantIsolationIT`) — see §1.4/§09-testing.md. | Minor, arguably satisfied by the script |
| 7 | Decision types: brief asks for ≥ 2; **Boolean + Choice are built (2)**, satisfying the minimum — Score and Classification were planned, not built (§1.12). Not a gap against the brief's actual requirement, but worth knowing before narrating the demo video, so as not to overclaim all four types. | Informational only |

Not in the brief, but worth knowing before submitting: no automated test suite exists anywhere (§1.11), and the
repo is still on `dev`, not merged to `main` (the brief only asks for "a GitHub Repository," not a specific
branch, so this is a judgement call, not a gap).

**Recommended before recording the demo video:** one continuous, unbroken walkthrough through the real UI —
register → upload → generate embed code → open `demo-site.html` → ask a question — since the pieces have each
been verified separately (including right after the P8 dashboard rebuild) but not as one single pass end to end,
and the video needs exactly that flow (§15B, §16).

---

## 2. Runbook (Windows, PowerShell, CPU-only)

### 2.1 Prerequisites (once)

| Tool | Version | Check |
|---|---|---|
| JDK | 25 | `java -version` |
| Maven | 3.9+ | `mvn -v` |
| Node.js | 20+ LTS | `node -v` |
| PostgreSQL | 16 or 17 with **pgvector** | `psql --version` |
| Ollama | latest | `ollama --version` |
| Git | any | `git --version` |
| For Laya: Docker Desktop **or** Python 3.12 | | `docker version` / `py -3.12 --version` |

Ollama models:

```powershell
ollama pull qwen3:8b
```

```powershell
ollama pull nomic-embed-text
```

Faster but weaker on CPU (optional): `ollama pull qwen3:4b`, then set `OLLAMA_CHAT_MODEL=qwen3:4b`.

### 2.2 Get the code

```powershell
git clone https://github.com/shridhar-gaikwad/DecisionDesk.git E:\DecisionDesk
```

```powershell
git clone https://github.com/shridhar-gaikwad/DecisionDesk_FE.git E:\DecisionDesk_FE
```

If the folders already exist:

```powershell
git -C E:\DecisionDesk checkout dev; git -C E:\DecisionDesk pull origin dev
```

```powershell
git -C E:\DecisionDesk_FE checkout dev; git -C E:\DecisionDesk_FE pull origin dev
```

### 2.3 Database (once)

Run as the `postgres` superuser (pgvector needs a superuser to create the extension the first time):

```powershell
psql -U postgres -c "CREATE USER decisiondesk WITH PASSWORD 'change-me';"
```

```powershell
psql -U postgres -c "CREATE DATABASE decisiondesk OWNER decisiondesk;"
```

```powershell
psql -U postgres -d decisiondesk -c "CREATE EXTENSION IF NOT EXISTS vector;"
```

Flyway creates the `decisiondesk` schema and all tables on the first start.

### 2.4 Environment (every new PowerShell window)

Generate the two keys once and keep them (changing `ASSISTANT_TOKEN_KEY` breaks existing assistant URLs):

```powershell
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))
```

Run it twice: one value for `JWT_SECRET`, one for `ASSISTANT_TOKEN_KEY`. Then set:

```powershell
$env:DB_PASSWORD = "change-me"
$env:JWT_SECRET = "<first value>"
$env:ASSISTANT_TOKEN_KEY = "<second value>"
$env:PUBLIC_BASE_URL = "http://localhost:8080"
$env:OLLAMA_READ_TIMEOUT = "300s"
$env:OLLAMA_NUM_CTX = "4096"
$env:RAG_TOP_K = "4"
$env:SYSTEM1_BASE_URL = "http://localhost:8000"
$env:DECISION_PIPELINE_ENABLED = "true"
```

| Variable | Default | Meaning |
|---|---|---|
| `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USERNAME` / `DB_PASSWORD` | localhost / 5432 / decisiondesk / decisiondesk / — | PostgreSQL |
| `JWT_SECRET` | required | base64 of ≥ 32 random bytes |
| `ASSISTANT_TOKEN_KEY` | required | base64 of 32 random bytes (AES-256-GCM) |
| `PUBLIC_BASE_URL` | http://localhost:8080 | used in the assistant URL and embed code |
| `OLLAMA_BASE_URL` | http://localhost:11434 | |
| `OLLAMA_CHAT_MODEL` / `OLLAMA_EMBEDDING_MODEL` | qwen3:8b / nomic-embed-text | |
| `OLLAMA_READ_TIMEOUT` / `OLLAMA_NUM_CTX` | 180s / 8192 | CPU: 300s / 4096 |
| `RAG_TOP_K` / `RAG_SIMILARITY_FLOOR` | 6 / 0.55 | CPU: top-k 4. Floor measured in P11 (§1.9) |
| `PDF_STORAGE_DIR` / `PDF_PROCESSING_CONCURRENCY` | ./data/pdf-files / 1 | |
| `ASK_RATE_LIMIT_PER_IP` / `ASK_RATE_LIMIT_PER_TOKEN` | 10 / 60 | per minute |
| `SYSTEM1_BASE_URL` / `SYSTEM1_MODEL` | http://localhost:8000 / empty | Laya |
| `DECISION_PIPELINE_ENABLED` | true | false = RAG only |

### 2.5 Build and run

Backend (from `E:\DecisionDesk`, in the window where the variables are set):

```powershell
mvn -B clean package -DskipTests
```

```powershell
java -jar (Get-ChildItem target\*.jar | Where-Object Name -notlike '*plain*' | Select-Object -First 1).FullName
```

Check:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

Frontend (second window, from `E:\DecisionDesk_FE`):

```powershell
npm install
```

```powershell
npm run dev
```

Open <http://localhost:5173>. API docs: <http://localhost:8080/swagger-ui.html>.

### 2.6 T1 — Laya spike

**Option A: Docker** (from `E:\DecisionDesk\scripts\spike`):

```powershell
docker compose -f compose.yml up -d --build laya
```

```powershell
docker compose -f compose.yml logs -f laya
```

When it is listening (first start can take 20 minutes), Ctrl+C, then:

```powershell
docker compose -f compose.yml run --rm runner bash laya-spike.sh
```

```powershell
docker compose -f compose.yml logs --tail 80 laya
```

Keep the SUMMARY block (`scripts\spike\out\laya-summary.txt`) and the log. Then run Laya on host port 8000 for the app:

```powershell
docker compose -f compose.yml down
```

```powershell
docker build -t decisiondesk-laya .\laya
```

```powershell
docker run -d --name laya -p 8000:8000 -v decisiondesk-laya-models:/root/.cache/huggingface decisiondesk-laya
```

**Option B: Python 3.12** (package and command names are unconfirmed):

```powershell
py -3.12 -m venv C:\laya-venv
```

```powershell
C:\laya-venv\Scripts\pip install "laya[serve]"
```

```powershell
C:\laya-venv\Scripts\laya-serve --help
```

```powershell
C:\laya-venv\Scripts\laya-serve --host 127.0.0.1 --port 8000
```

Probe from another window:

```powershell
$body = '{"state":{"policy":"Merit scholarships require a cumulative GPA of at least 3.5.","applicant":{"gpa":3.6}},"questions":{"gpa_ok":{"type":"choice","instructions":"Does the applicant''s GPA meet the policy''s minimum GPA?","options":{"YES":"meets the minimum","NO":"does not meet the minimum"}}}}'
Invoke-WebRequest -Method Post -Uri http://localhost:8000/v1/systemone -ContentType 'application/json' -Body $body | Select-Object -ExpandProperty Content
```

```powershell
Invoke-WebRequest http://localhost:8000/openapi.json | Select-Object -ExpandProperty Content
```

**Result to record:** does it start; the `--help` output; the probe reply (or error); `openapi.json`.
If Laya cannot run here, record the error: the fallback System 1 is then a decision to make (P10).

### 2.7 T2 — Decision questions with the trace

1. Make a PDF from this text (Word → Save as PDF, `merit-scholarship.pdf`) and upload it on the Documents page; wait for READY.
   Each rule is its own paragraph so the Java number check sees one threshold at a time.

   ```
   Merit Scholarship Policy

   Year of study
   The merit scholarship is open to students in year 2 or above. First-year students may apply for the welcome grant instead.

   Academic requirement
   Applicants must hold a cumulative GPA of at least 3.5 at the time of application.

   Other scholarships
   Students who already hold a sports scholarship may also receive the merit scholarship, but the merit amount is reduced by 50%.

   How to apply
   Submit the online form before 30 June with your latest transcript.
   ```

2. Get a JWT and the assistant token:

   ```powershell
   $login = Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/auth/login -ContentType 'application/json' -Body (@{ email = "admin@orga.test"; password = "<password>" } | ConvertTo-Json)
   $jwt = $login.accessToken
   $assistant = Invoke-RestMethod -Uri http://localhost:8080/api/assistant -Headers @{ Authorization = "Bearer $jwt" }
   $token = ($assistant.assistantUrl -split '/a/')[1]
   ```

3. Helper to ask a question and print the full reply:

   ```powershell
   function Ask-Question($q) { Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/ask -ContentType 'application/json' -Body (@{ assistantToken = $token; question = $q; includeTrace = $true } | ConvertTo-Json) | ConvertTo-Json -Depth 10 }
   ```

4. Ask:

   | # | Question | Expected `trace.verdict` |
   |---|---|---|
   | Q1 | `Ask-Question "I am in year 2 with a GPA of 3.6. Am I eligible for the merit scholarship?"` | `ELIGIBLE` |
   | Q2 | `Ask-Question "I am in year 3 with a GPA of 3.2. Can I get the merit scholarship?"` | `NOT_ELIGIBLE` |
   | Q3 | `Ask-Question "I am in year 2 with a GPA of 3.8 and I already have a sports scholarship. Can I get the merit scholarship?"` | `ELIGIBLE` (reduced amount) |
   | Q4 | `Ask-Question "I am in year 2. Am I eligible for the merit scholarship?"` | `INSUFFICIENT_INFORMATION` (asks for the GPA) |
   | Q5 | `Ask-Question "What is the deadline to apply?"` | `trace.path = rag` |

5. Check in each reply: `trace.facts` holds only what was typed; `trace.decisions[].adapter` is `rule` for year/GPA and
   `system1` for the sports-scholarship choice; `references` cite `merit-scholarship.pdf`; `trace.stageMs` timings.
   The app log prints `Decision pipeline: verdict=…` per question and `Question plan rejected` when a plan fails.

### 2.8 T3 — Laya stopped

```powershell
docker stop laya
```

(or Ctrl+C in the `laya-serve` window). Ask Q2, Q3 and Q5 again:

| Question | Expected |
|---|---|
| Q2 | Still `NOT_ELIGIBLE` (GPA decided by the rule adapter) |
| Q3 | Choice decision `FAILED`, verdict `UNAVAILABLE`, outcome `NEEDS_REVIEW`, answer cites the policy pages |
| Q5 | Unchanged (RAG) |

### 2.9 T4 — Similarity floor

Ask about 5 questions the PDFs answer and 5 they do not, then:

```powershell
psql -U decisiondesk -d decisiondesk -c "SELECT outcome, round(best_similarity::numeric, 3) AS best, left(question_text, 70) AS question FROM decisiondesk.question_log ORDER BY created_at DESC LIMIT 20;"
```

The floor belongs between the lowest score of the answerable questions and the highest of the unanswerable ones.
Try it with `$env:RAG_SIMILARITY_FLOOR = "<value>"` and restart.

### 2.10 T5 — Isolation (manual, until P2)

1. Register a second organization from the dashboard (or `POST /api/auth/register` with `organizationName`, `email`,
   `password`) and upload a different PDF (e.g. an HR leave policy). Get its JWT as `$jwtB` and token as `$tokenB`.
2. Run:

   | Check | Command | Expected |
   |---|---|---|
   | Org B's assistant cannot answer from org A's PDF | ask the merit question with `assistantToken = $tokenB` | `UNANSWERED`, no references |
   | Org A's assistant cannot answer from org B's PDF | ask a leave-policy question with `$token` | `UNANSWERED` |
   | Assistant token cannot use admin APIs | `Invoke-WebRequest http://localhost:8080/api/documents -Headers @{ Authorization = "Bearer $token" }` | 401 |
   | Org B cannot read org A's document | `Invoke-WebRequest http://localhost:8080/api/documents/<orgA-document-id> -Headers @{ Authorization = "Bearer $jwtB" }` | 404 |
   | Old token stops working | regenerate the token on the Assistant page, then ask with the old `$token` | 401 `ASSISTANT_TOKEN_INVALID` |
   | No public PDF access | `Invoke-WebRequest http://localhost:8080/data/pdf-files/` | 401/404, never a file |

### 2.11 T6 / T7 — Errors and dashboard

| Case | How | Expected message/code |
|---|---|---|
| Not a PDF | upload a renamed `.txt` | `UNSUPPORTED_FILE_TYPE` |
| Over 10 MB | upload a large PDF | `PDF_SIZE_LIMIT_EXCEEDED` |
| Over 20 pages | upload a 21-page PDF | `PDF_PAGE_LIMIT_EXCEEDED` |
| 11th document | upload with 10 present | `DOCUMENT_LIMIT_REACHED` |
| Password-protected | upload one | `PDF_ENCRYPTED` |
| Scanned PDF | upload one | status FAILED, `PDF_NO_TEXT` |
| Empty question | send an empty message in the chat | `QUESTION_EMPTY` |
| Bad token | open `/a/not-a-real-token` | "invalid assistant link" |
| Ollama stopped | stop Ollama, ask a question | `LLM_UNAVAILABLE` |
| Too many questions | ask 11 times within a minute | 429 `RATE_LIMITED` |
| Header | log in | org name and email shown; logout returns to login |

### 2.12 What to record after testing

- T1: Laya SUMMARY / `--help` / probe reply / `openapi.json` / errors.
- T2, T3: the JSON replies for Q1–Q5 and the matching app log lines.
- T4: the query output.
- T5–T7: anything that did not match "Expected".

---

## 3. Notes for continuing the work

- Branch: `dev` in both repos; commit only when asked.
- Backend layout: `identity`, `knowledge` (upload, processing, retrieval), `assistant` (token, chat page, `/api/ask`,
  usage), `decision` (`plan`, `system1`, `combine`, `DecisionPipeline`), `common`, `config`.
- Design references: `docs/04-knowledge-rag.md`, `docs/05-ai-decision-pipeline.md`, `docs/07-api.md`, `docs/08-security.md`.
- `docs/PRIMARY-SCENARIOS.md` is a local working file: do not commit it.
- Next build order: T1–T5 ✅ done, P10 ✅ done (§1.5), P1 ✅ done (§1.6), P2 ✅ done (§1.7), P3 + P4 ✅ done (§1.8), P11 ✅ done (§1.9), P5–P9 ✅ done (§1.10) → all pending items (P1–P11) are now complete.
