# 01 — Requirements

Source of truth: the approved [Assessment & Implementation Plan](DecisionDesk-Assessment-Plan.docx) (§1, §2, §13, §15). `§n` references point to sections of the assignment brief, as cited in that plan.

## Labels

Every requirement and design item in these docs carries one label.

| Label | Meaning |
|---|---|
| **[E]** Explicit | Stated in the assignment brief. `[E §3]` = brief section 3 |
| **[I]** Inferred | Not stated, but needed for an explicit requirement to work |
| **[R]** Recommended | Our suggestion. Can be cut if time runs short |
| **[C]** Constraint | Locked project decision, not from the brief (Java 25, microservices, local models, Laya) |

## Scope [E]

A SaaS where each organization registers, uploads up to 10 PDFs (≤ 20 pages, ≤ 10 MB each) and gets a public, token-based assistant URL plus embed code. Visitors ask questions without logging in. The backend resolves the tenant from the token, retrieves only that tenant's knowledge, has an LLM decompose the question into typed sub-questions, has a System 1 model answer them (in parallel where independent), combines the answers in Java, and has the LLM write a grounded answer with `File.pdf — Page N` references, or say plainly that the knowledge base does not cover the question.

Grading weights [E §19]: AI Architecture 30% · Question Decomposition & Decision Making 25% · Product & UX 20% · Knowledge Grounding 15% · Engineering Quality 10%. Tenant isolation is a pass/fail gate [E §1, §11].

## Functional requirements

| ID | Requirement | Label | MoSCoW |
|---|---|---|---|
| FR-01 | Register an organization with its first admin user, in one transaction | [E §2] | Must |
| FR-02 | Log in / log out; JWT-protected dashboard | [E §2, §12] | Must |
| FR-03 | Dashboard shows org name and current user | [E §12] | Must |
| FR-04 | Each org has exactly one isolated knowledge base and one assistant | [E §1] | Must |
| FR-05 | Upload PDF with limits: 10 documents/org, 20 pages/PDF, 10 MB/PDF, with meaningful errors | [E §3] | Must |
| FR-06 | List documents (name, pages, size, status, date) and limit usage ("7 / 10") | [E §3, §12] | Must |
| FR-07 | Delete a document with its chunks and embeddings; upload a replacement | [E §3] | Must |
| FR-08 | Process PDFs: per-page extraction, chunking, embeddings, vector index, page metadata | [E §3] | Must |
| FR-09 | Generate a unique, opaque assistant token and public URL | [E §3] | Must |
| FR-10 | Regenerate the token; the old one stops working at once | [E §12] | Must |
| FR-11 | Copyable embed code (iframe) | [E §3, §12] | Must |
| FR-12 | Public chat page, no login, works inside an iframe on an external page | [E §3, §4] | Must |
| FR-13 | `POST /api/ask` with assistant token + question | [E §11] | Must |
| FR-14 | LLM understands and decomposes the question into typed sub-questions | [E §6] | Must |
| FR-15 | System 1 evaluates Boolean / Choice decisions (brief: ≥ 2 types; plan: all 4 — **built: Boolean + Choice only**, which meets the brief's minimum) | [E §6, §7] | Must |
| FR-16 | Independent decisions run in parallel | [E §6] "encouraged" | Should |
| FR-17 | Decision results are combined by deterministic application code, not a prompt | [E §6, §8] | Must |
| FR-18 | LLM writes the final answer from the combined result + retrieved context | [E §6] | Must |
| FR-19 | Every answer carries source references (document + page) where possible | [E §4, §9] | Must |
| FR-20 | Honest "not in the knowledge base" reply instead of a fabricated answer | [E §9] | Must |
| FR-21 | Usage counts: asked / answered / unable / needs review | [E §12] "encouraged" | Should |
| FR-22 | Decision trace visible in demo mode (stages, decisions, confidence, timings) | [R] supports the §16 video | Should |
| FR-23 | Multi-turn chat memory | not required | Won't (MVP) |
| FR-24 | Multiple users per org, invitations, roles | not required | Won't (MVP) |
| FR-25 | Hybrid retrieval (vector + full-text, Reciprocal Rank Fusion) | [R] | Could — **built** |
| FR-26 | PostgreSQL Row-Level Security as a second isolation wall | [R] | Could |
| FR-27 | JS loader embed (`<script data-assistant=…>`) next to the iframe | [R] | Could |
| FR-28 | System 1 sufficiency check: "do the retrieved sources answer this?" | [R] | Should |

Conversation handling [I]: each question is answered on its own. A `question_log` row is stored per question; a client-side `sessionId` is kept so memory can be added later without a schema change [R].

## Non-functional requirements

| ID | Area | Requirement for the MVP | Label |
|---|---|---|---|
| NFR-01 | Security | Admin APIs need a JWT; the assistant token only reaches public endpoints; documents are never served publicly; secrets come from env vars | [E §11, §15] |
| NFR-02 | Tenant isolation | `organization_id` filter enforced in the repository/SQL layer, never taken from client input; automated tests prove it | [E §1, §11] |
| NFR-03 | Scalability | Stateless services; bounded thread pools; HNSW vector index. No load target is given, so no further optimisation | [I] |
| NFR-04 | Performance | `/api/ask` p95 target ~10 s on a machine with a GPU, to be measured; CPU-only is slower and documented. System 1 calls run in parallel | [I] |
| NFR-05 | Maintainability | Ports and adapters for LLM, embeddings, System 1 and storage, so providers swap by config | [R] |
| NFR-06 | Reliability | Timeouts and one retry on LLM / System 1 calls; document status machine so failed processing is visible and retryable | [E §13] |
| NFR-07 | Error handling | RFC 9457 ProblemDetail with stable error codes and user-friendly messages | [E §13] |
| NFR-08 | Observability | Structured logs with `traceId` and `orgId`; Actuator health; Micrometer timers per pipeline stage | [R] |
| NFR-09 | API design | REST + JSON, unversioned for the MVP, OpenAPI via springdoc | [E §11] + [R] |
| NFR-10 | Consistency | Document-limit check and insert in one transaction; chunks deleted with their document (FK cascade) | [I] |
| NFR-11 | Extensibility | New decision type = new enum value + adapter mapping; new LLM = new Spring AI starter | [R] |
| NFR-12 | Privacy | Only retrieved chunks reach the models, never whole files; no full PII in logs; all models run locally, so no document text leaves the host | [R] + [C] |
| NFR-13 | Cost / runtime | Runs fully locally with free models (Ollama, Laya); no paid API key needed; one `docker compose up` | [C] |

## Acceptance criteria

| ID | Accepted when |
|---|---|
| FR-01 | Register returns 201 + JWT; `organization` and `app_user` rows exist; a duplicate email returns 409 `EMAIL_ALREADY_REGISTERED` and creates nothing |
| FR-02 | Login with valid credentials returns a JWT (1 h); wrong password returns 401; admin routes without a valid JWT return 401 |
| FR-03 | `GET /api/me` returns user email and org name; the dashboard header shows both |
| FR-04 | Isolation scenarios T1–T15 in [09-testing](09-testing.md) pass |
| FR-05 | 10.1 MB → 413 `PDF_SIZE_LIMIT_EXCEEDED`; 21 pages → 422 `PDF_PAGE_LIMIT_EXCEEDED`; 11th document → 409 `DOCUMENT_LIMIT_REACHED`; renamed `.exe` → 422 `UNSUPPORTED_FILE_TYPE`; two parallel uploads at 9/10 → exactly one succeeds |
| FR-06 | `GET /api/documents` returns each document's name, pages, size, status, date and `documentsUsed / documentsMax` |
| FR-07 | After delete, the document, its chunks and its file are gone and its content is no longer retrievable; replace keeps the slot count |
| FR-08 | A 3-page fixture reaches `READY`; every chunk has the correct `page_number`; no chunk spans two pages; a scanned PDF ends `FAILED` with `PDF_NO_TEXT` |
| FR-09 | Token is 32 random bytes (base64url); only its hash and ciphertext are stored; the URL reveals no org id, credentials or content |
| FR-10 | After regenerate, the old token gets 401 `ASSISTANT_TOKEN_INVALID` on the next request |
| FR-11 | `GET /api/assistant/embed-code` returns an iframe snippet that loads the chat on an external HTML page |
| FR-12 | `/a/{token}` loads in an iframe on `demo-site.html` without login; the dashboard itself refuses framing |
| FR-13 | Valid token + question returns 200 with `answer`, `references`, `outcome`; empty question → 400 `QUESTION_EMPTY` |
| FR-14 | The understand step returns a plan that passes validation (types, ≤ 6 decisions, known keys, facts present in the question) for Q4, Q5, Q6, Q10, Q11 |
| FR-15 | Q3 (Choice) and Q4 (Boolean + Choice) each show the expected decision type in the trace. Q10 was redesigned to 2× Boolean (Score was never built); `questionType` routing comes from the LLM's own plan output, not a separate Classification decision |
| FR-16 | For Q4, the trace shows the decisions overlapping in time; decide-stage time ≈ the slowest single call, not the sum |
| FR-17 | `CombinationEngineTest` passes; no LLM call exists between decision results and the verdict |
| FR-18 | The answer states the Java verdict; an answer that contradicts it is regenerated once, then flagged `NEEDS_REVIEW` |
| FR-19 | Every reference maps to a chunk returned by the org-filtered retrieval; citations are built from DB rows, not LLM text |
| FR-20 | Q8 and Q12 return `UNANSWERED` with the fixed "not in the knowledge base" message and no references |
| FR-21 | `GET /api/usage` returns counts per outcome for the caller's org only (T14) |
| FR-22 | With demo mode on, `includeTrace=true` returns stages, decisions, confidence, adapter and timings; with it off, no trace is returned |
| FR-25 | Recall@6 on Q1–Q12 is equal to or better than vector-only retrieval |
| FR-26 | With RLS on and the app filter removed in a test, cross-org reads still return zero rows |
| FR-27 | The script embed renders the same chat as the iframe |
| FR-28 | For an off-topic question with weakly similar chunks, the sufficiency check returns FALSE and the outcome is `UNANSWERED` or `NEEDS_REVIEW` |

## Traceability

### Brief → requirements

| Brief section | Requirements |
|---|---|
| Objective, §6, §8, §20 (LLM + System 1) | FR-14 – FR-18, FR-22 |
| §1 Product & multi-tenancy | FR-04, NFR-02 |
| §2 Organization account | FR-01 – FR-03 |
| §3 Knowledge base & assistant | FR-05 – FR-12 |
| §4 Visitor experience | FR-12, FR-19 |
| §5 Question pipeline | FR-13 – FR-20 |
| §7 Decision types | FR-15 |
| §9 Knowledge-grounded answers | FR-19, FR-20, FR-28 |
| §10 Question coverage | Q1 – Q12 in [09-testing](09-testing.md) |
| §11 Backend API & security | FR-13, NFR-01, NFR-02 |
| §12 Dashboard | FR-03, FR-06, FR-10, FR-11, FR-21 |
| §13 Error handling | NFR-06, NFR-07, error table in [07-api](07-api.md) |
| §15 – §18 Submission | README, `.env.example`, Flyway, test data, video |

### Requirement → module → API → verification

**As built, no automated test suite exists** (see [09-testing](09-testing.md) for why and what was done
instead). The "Verified by" column below is the *original plan*; where something was actually checked this
session, it was checked manually or with `scripts/isolation-check.ps1` — see
[docs/STATUS-AND-RUNBOOK.md](STATUS-AND-RUNBOOK.md) for what was actually run and when.

| ID | Module | API | Planned verification (not built) |
|---|---|---|---|
| FR-01, FR-02, FR-03 | identity | `/api/auth/register`, `/api/auth/login`, `/api/me` | `AuthIT` |
| FR-04 | all | all | `TenantIsolationIT` (T1–T15) — partially covered live by `scripts/isolation-check.ps1` |
| FR-05, FR-06, FR-07 | knowledge | `/api/documents/**` | `DocumentUploadIT`, T2–T4, T12, T13 |
| FR-08 | knowledge | async pipeline | `DocumentProcessingIT`, `ChunkerTest` |
| FR-09, FR-10, FR-11 | assistant | `/api/assistant/**` | `AssistantTokenIT`, T11 |
| FR-12 | assistant + dashboard | `/a/{token}`, `/api/public/assistant/{token}` | E2E script, manual demo |
| FR-13 | assistant | `/api/ask` | `AskFlowIT` |
| FR-14 | assistant | Ollama chat | `QuestionPlanValidatorTest`, live eval |
| FR-15, FR-16 | decision | in-process, called from `assistant` | `SystemOneAdapterTest`, `DecisionServiceIT`, live eval |
| FR-17 | decision | — | `CombinationEngineTest` |
| FR-18 – FR-20 | assistant | `/api/ask` | `AskFlowIT`, Q1–Q12 live eval |
| FR-21 | assistant | `/api/usage` | `UsageIT`, T14 |
| FR-22 | assistant | `/api/ask` (`includeTrace`) | `AskFlowIT` — manually verified live this session (STATUS-AND-RUNBOOK.md §1.8) |
| FR-25 | knowledge | in-process, called from `assistant` | `HybridSearchRepositoryIT`, recall table — built, not re-verified by an automated test |
| FR-26 | Postgres | — | `RlsIT` — not built at all (RLS itself is a known limitation) |
| FR-28 | decision | in-process, called from `assistant` | `AskFlowIT`, live eval |

## Open questions for the company (plan §15.9)

1. Do purely deterministic rules count as a "System 1 model", or must a learned model be used? (We use Laya, with rules only for numeric comparisons.)
2. Should decision models be configured per organization, or is per-question decomposition expected?
3. Is multi-turn memory expected, or is single-question Q&A enough?
4. Should a replacement document keep its slot (not count toward the 10 limit)?
5. Must the assistant URL stay viewable at any time, or is "shown once" acceptable?
6. Is a hosted deployment valued, or is local Docker Compose sufficient?
7. Should the embed restrict which domains may host the assistant?
8. Given 2–3 days, would a modular monolith be judged equally to microservices?
