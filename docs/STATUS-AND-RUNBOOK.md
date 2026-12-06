# DecisionDesk: status and runbook

This page is the working checklist. It lists what is built and what is still pending against the assignment brief
(`AI_Knowledge_Decision_Assistant_Assignment.pdf`), what still needs a test run, and the exact commands to build,
run and verify everything on a CPU-only Windows machine.

Last updated: 2026-12-06 · backend `dev` at `b8d7d07` · frontend `dev`.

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
| P1 | **Test data:** 2 orgs, 2–3 PDFs each, 10+ questions (direct, policy, procedural, comparison, ≥ 2 multi-condition, ≥ 1 multi-decision, ≥ 1 not in the knowledge base) with expected outcomes | 10, 15A, 18 | Mandatory. Goes in `sample-data/` |
| P2 | **Isolation check script:** two orgs, cross-org questions, assistant token on admin APIs, other org's document id, old token after regenerate | 11 ("explicitly test isolation") | Mandatory. A runnable script, not unit tests |
| P3 | **Trace only in demo mode:** return the trace only when the assistant's `demoMode` is on; show it under each answer in the chat page | 16 (video) | `demoMode` already exists on the assistant |
| P4 | Skip the plan step when the org has no READY documents | — | Saves one LLM call |
| P5 | `.env.example` with every variable | 15A | Mandatory |
| P6 | README rewrite: setup, architecture diagram, knowledge base, AI architecture, security, endpoints, known limitations | 15A, 17 | Mandatory. Current README describes the original microservices plan |
| P7 | Docker Compose: Postgres + pgvector, Ollama (+ model pull), Laya, app | 15B | One-command run |
| P8 | Dashboard build served by Spring Boot (same origin, SPA fallback) | 15B | |
| P9 | Align docs with the built single-app design (`02-architecture`, `PROGRESS.md`, ADR-0001) | 17, 19 | |
| P10 | Adjust `SystemOneClient` to Laya's real request/response format | 6 | After test T1 |
| P11 | Set the similarity-floor default from measured scores | 9 | After test T4 |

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
| T1 | Laya spike: does `laya-serve` install/run on CPU; real `/v1/systemone` request and reply format | §6 System 1 | ⏳ not run |
| T2 | Decision questions Q1–Q5 with the trace | §6, §7, §8, §10 | ⏳ not run |
| T3 | Laya stopped: number checks still decide; choice → `NEEDS_REVIEW` | §13 decision-model failure | ⏳ not run |
| T4 | Similarity floor: `best_similarity` for answerable vs unanswerable questions | §9 | ⏳ not run |
| T5 | Isolation: two orgs (manual now, script after P2) | §1, §11 | ⏳ not run |
| T6 | Error cases from the dashboard and chat | §13 | ⏳ partly checked |
| T7 | Dashboard: org name + email in the header, logout, expired session → login | §12 | ⏳ not checked |
| T8 | Embedded assistant on the demo page | §3, §16 | ✅ works |
| T9 | Upload → READY → RAG answer with page references | §3, §4, §9 | ✅ works |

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
| `RAG_TOP_K` / `RAG_SIMILARITY_FLOOR` | 6 / 0.45 | CPU: top-k 4 |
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
- Next build order: P1 → P2 → P3 + P4 → (T1–T5 results) P10, P11 → P5–P9 packaging.
