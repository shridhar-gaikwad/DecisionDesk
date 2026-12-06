# 09 — Testing

Source: plan §13. Labels: see [01-requirements](01-requirements.md#labels).

**Status (2026-12-06): this was the test plan; it was not built.** `src/test/java` holds only the default
Spring Boot smoke test (`DecisionDeskApplicationTests`) that checks the context loads — none of the unit,
repository, integration, adapter or isolation test classes named below exist, there is no GitHub Actions
workflow, and `docs/eval-results.md` was never generated. This section is kept as the original plan (useful as a
record of what *should* exist and why), not as a description of what's in the repo.

What verification actually happened instead, done manually and with scripts rather than `mvn verify`:

| What the plan asked for | What was actually done | Where |
|---|---|---|
| `TenantIsolationIT` (T1–T15) | `scripts/isolation-check.ps1`, a runnable PowerShell script covering the isolation guarantee (not every T-scenario by number) against two real, running organizations | [docs/STATUS-AND-RUNBOOK.md §1.7](STATUS-AND-RUNBOOK.md) |
| `LiveEvaluationIT` (Q1–Q12, recall@6, similarity calibration) | `sample-data/` (real PDFs + `questions.json`) seeded against a running instance and spot-checked by hand; a live similarity measurement over 10 questions to set `RAG_SIMILARITY_FLOOR` | [§1.6](STATUS-AND-RUNBOOK.md), [§1.9](STATUS-AND-RUNBOOK.md) |
| `AskFlowIT` (trace gating, demo mode) | Live `curl`/browser checks of `/api/ask` with `includeTrace` on and off, demo mode on and off | [§1.8](STATUS-AND-RUNBOOK.md) |
| Everything else below (`CombinationEngineTest`, `ChunkerTest`, `DocumentProcessingIT`, `AssistantTokenIT`, `SystemOneAdapterTest`, `ErrorHandlingIT`, CI) | Not run in any automated or manual form beyond ordinary development use | — |

Test the deterministic parts thoroughly, stub the AI parts so tests are repeatable, then run one small recorded evaluation against the real local models. The tenant isolation suite is the one the brief explicitly demands [E §11].

## Test layers

| Layer | Tools | Covers | Test classes |
|---|---|---|---|
| Unit | JUnit 5, Mockito, AssertJ | Pure logic | `CombinationEngineTest`, `ChunkerTest`, `QuestionPlanValidatorTest`, `AssistantTokenServiceTest` (generate/hash/encrypt), `ProblemDetailMappingTest` |
| Repository | `@DataJpaTest` / `@JdbcTest` + Testcontainers `pgvector/pgvector:pg17` | SQL correctness and tenant filters | `HybridSearchRepositoryIT`, `DocumentRepositoryIT` (cascade, unique `(org, sha256)`) |
| Integration | `@SpringBootTest` + Testcontainers + WireMock (Ollama API and `/v1/systemone` stubs) | Full service behaviour | `AuthIT`, `DocumentUploadIT`, `DocumentProcessingIT`, `AssistantTokenIT`, `AskFlowIT`, `UsageIT`, `DecisionServiceIT` |
| API / contract | MockMvc or `RestTestClient` | Status codes, error codes, auth rules | `ErrorHandlingIT` (401 without JWT, 413 at 11 MB, 409 on 11th document) |
| Adapter | WireMock | Mapping to and from `/v1/systemone`; timeouts | `SystemOneAdapterTest` (Boolean → 2-option choice; timeout → `FAILED`; retry once) |
| Isolation | Testcontainers, two orgs | The brief's pass/fail gate | `TenantIsolationIT` (T1–T15) |
| PDF processing | Fixture PDFs in `src/test/resources/pdfs` | Edge files | 21-page, encrypted, scanned (image only), empty, renamed `.txt`, valid 3-page with known text on page 2 |
| Live evaluation | `@Tag("live")`, real Ollama + Laya | Real accuracy | `LiveEvaluationIT`: Q1–Q12 + 20 labelled decisions; writes a results table |
| End-to-end | Docker Compose + script (REST Assured or shell) | The brief's mandatory flow | Register → upload → READY → token → ask → answer with references |

Spring Boot 4 `@ServiceConnection` wires Testcontainers into the context [R]. `mvn verify` runs everything except `live`; `mvn verify -Plive` adds it [R].

## Tenant isolation scenarios — `TenantIsolationIT`

Set-up: **Org A "Riverside University"** and **Org B "Northwind Corp"**. Both have a leave policy with different numbers (A: 12 days, B: 20 days), plus one unique fact each.

| # | Scenario | Expected |
|---|---|---|
| T1 | Org A JWT lists documents | Only A's documents |
| T2 | Org A JWT `GET /api/documents/{B's id}` | 404 |
| T3 | Org A JWT `DELETE /api/documents/{B's id}` | 404; B's document still exists |
| T4 | Org A JWT `POST /api/documents/{B's id}/reprocess` | 404 |
| T5 | Repository: search org A with the embedding of B's unique fact | Zero rows from B, even when B's chunk is the nearest vector overall |
| T6 | Ask A's assistant about B's unique fact | `UNANSWERED`; no reference to B's file |
| T7 | Ask both assistants "How many leave days do I get?" | A says 12 citing A's file; B says 20 citing B's file |
| T8 | A's assistant token on `GET /api/documents` | 401 (an assistant token cannot reach the dashboard) |
| T9 | Forged JWT with `org_id` changed to B (bad signature) | 401 |
| T10 | Body or query `organizationId=B` on any admin endpoint | Ignored; operates on A |
| T11 | Regenerate A's token, then use the old one | 401 `ASSISTANT_TOKEN_INVALID` |
| T12 | Same PDF uploaded by A and B | Both succeed (dedup is per org) |
| T13 | Delete A's document | B's chunk count unchanged |
| T14 | Usage stats for A | Count only A's questions |
| T15 | — | **Not applicable as built**: there is no `/internal/retrieve` endpoint to call from outside — retrieval is an in-process method call, not a network-reachable route ([ADR-0007](adr/0007-single-module-app.md)) |

## Decision-logic scenarios — `CombinationEngineTest`

| Input | Expected |
|---|---|
| All conditions TRUE | `ELIGIBLE` |
| One FALSE, others UNKNOWN | `NOT_ELIGIBLE` with that reason (three-valued `ALL_OF`) |
| GPA fact missing | `INSUFFICIENT_INFORMATION`, missing = `gpa` |
| Deciding input `UNCERTAIN` (confidence 0.55) | `NEEDS_REVIEW` |
| Deciding input `FAILED` | `UNAVAILABLE` |
| Choice `stacking = NOT_ALLOWED` | `NOT_ELIGIBLE`, reason "cannot hold both" |
| `ANY_OF` with one TRUE and one FAILED | TRUE (the failure does not decide the outcome) |
| Overall confidence | Minimum of the deciding inputs |

`QuestionPlanValidatorTest`: unknown type, > 6 decisions, 1 or 11 choice options, unknown combine key, bundled condition, fact not in the question → each rejected with a clear reason.

## Test data [E §18]

`sample-data/` (named `test-data/` in the original plan) holds the PDFs (written by us, 2–5 pages each),
`questions.json` with expected outcomes and pages, and `seed.ps1`, a PowerShell seed script that registers both
orgs, uploads the PDFs and prints the assistant URLs.

| Org | PDFs |
|---|---|
| Riverside University | `Scholarship_Rules.pdf` (merit, sports, need-based; GPA/year rules; stacking rules), `Student_Leave_Policy.pdf`, `Exam_Procedures.pdf` |
| Northwind Corp (HR) | `Employee_Leave_Policy.pdf` (different numbers), `Remote_Work_Policy.pdf`, `Expense_Reimbursement.pdf` |

Brief minimums [E §18]: ≥ 2 orgs ✔ · 2–3 PDFs each ✔ · 10+ questions ✔ (12) · ≥ 2 multi-condition ✔ (Q4, Q5, Q6, Q10) · ≥ 1 needing multiple decisions ✔ (Q4) · ≥ 1 not in KB ✔ (Q8, Q12).

## The 12 test questions

| # | Org | Question | Brief §10 type | Decisions | Expected |
|---|---|---|---|---|---|
| Q1 | Riverside | What is the minimum GPA for the merit scholarship? | Direct | Sufficiency (Boolean) | Answer + page |
| Q2 | Riverside | How do I apply for a re-exam? | Procedural | Sufficiency | Steps + page |
| Q3 | Riverside | Which scholarship category fits a student with family income below the threshold? | Policy | Choice | `NEED_BASED` + page |
| Q4 | Riverside | I'm in year 2, GPA 3.6, with a sports scholarship — am I eligible for merit? | Multi-condition, multiple decisions | 2 Boolean + 1 Choice | `ELIGIBLE` (reduced amount), 2 pages |
| Q5 | Riverside | I'm in year 1 with a 3.9 GPA — am I eligible for merit? | Multi-condition | 2 Boolean | `NOT_ELIGIBLE` (year) |
| Q6 | Riverside | I have a 3.7 GPA, am I eligible for merit? | Multi-condition, missing fact | 2 Boolean | `INSUFFICIENT_INFORMATION`, asks for the year |
| Q7 | Riverside | Compare merit and need-based scholarships | Comparison | Sufficiency | Side by side + pages |
| Q8 | Riverside | What is the cafeteria menu on Friday? | Not in KB | — | `UNANSWERED` |
| Q9 | Northwind | How many paid leave days do I get? | Direct + isolation | Sufficiency | 20 days (not Riverside's 12) |
| Q10 | Northwind | Can I work from another country for 2 weeks if my manager approves? | Multi-condition | 2× Boolean (duration, manager approval) — adapted from the original Boolean + Score design since Score was never built; see `sample-data/questions.json`'s note on Q10 | Verdict `ELIGIBLE` |
| Q11 | Northwind | Is a ₹8,000 client dinner reimbursable without pre-approval? | Boolean + numeric rule | Boolean (Laya) + rule | Verdict + page |
| Q12 | Northwind | What is the merit scholarship GPA? | Not in KB / cross-tenant | — | `UNANSWERED` |

Classification runs on every question and routes it (see [05-ai-decision-pipeline](05-ai-decision-pipeline.md#2-classify-and-route)).

## Live evaluation and recorded results [R]

`LiveEvaluationIT` (`@Tag("live")`) runs Q1–Q12 against the real stack and writes `docs/eval-results.md` with, per question: expected vs actual outcome, expected page found in top-6 (recall@6), decision values and confidence, and latency per stage. It also scores 20 hand-labelled decisions to measure Laya's accuracy and calibrate thresholds. Re-run it after changing chunking, the similarity floor, prompts or the Laya checkpoint; the README links the latest table.

## CI [R]

Planned: a GitHub Actions workflow on `dev` pushes and pull requests (`mvn -B verify` on Java 25, Testcontainers
using the runner's Docker). **Not built** — there is no `.github/` directory in this repo.
