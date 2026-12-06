# 05 — AI decision pipeline (LLM + System 1 + combiner)

Source: plan §8, §9, §5.5, §5.6. Labels: see [01-requirements](01-requirements.md#labels). Decision records: [ADR-0004 Laya](adr/0004-system1-laya.md), [ADR-0005 Ollama](adr/0005-local-ollama-models.md).

## Principle

**The LLM plans, System 1 decides, Java combines, the LLM explains** [E §6, §8].
"Question → LLM → answer and all decisions" fails the brief's objective, so the verdict is always computed in Java from typed System 1 results. The LLM only phrases a verdict that already exists.

| Layer | Does | Never does |
|---|---|---|
| LLM — understand (`qwen3:8b`) | Rewrites the question into search queries; extracts facts the user stated (`yearOfStudy=2`, `gpa=3.6`); proposes typed sub-questions and a combination expression, as validated JSON | Decide anything; invent facts the user did not state |
| Retrieval (code) | Finds policy clauses per sub-question, tenant-filtered | Use another org's data |
| System 1 (Laya) | Answers each typed sub-question against a small state (clause + facts) with probabilities | Write prose; see other sub-questions |
| Rule adapter (code) [R] | Pure numeric comparisons when both operands are extracted values (`3.6 ≥ 3.5`) | Interpret policy language |
| Combiner (Java) | Evaluates the expression with three-valued logic, applies thresholds, returns verdict + reasons | Call any model |
| LLM — explain (`qwen3:8b`) | Writes the answer from the verdict, reasons and numbered sources | Change the verdict |

## Ask flow

```mermaid
sequenceDiagram
  actor Visitor
  participant AS as assistant.AskService
  participant LLM as Ollama (qwen3:8b)
  participant KS as knowledge.RetrievalService
  participant DS as decision.DecisionPipeline
  Visitor->>AS: POST /api/ask (token, question)
  Note over AS: rate limit per token and IP (in-process)
  AS->>AS: SHA-256(token) → ACTIVE assistant → orgId
  AS->>LLM: understand: type, facts, search queries, typed decisions (JSON schema)
  AS->>AS: validate plan, else fall back to plain RAG
  AS->>KS: retrieve(orgId, queries) — in-process call
  KS-->>AS: top-k chunks with document + page
  alt no chunk above the similarity floor
    AS-->>Visitor: not in the knowledge base (UNANSWERED)
  else relevant chunks found
    opt decisions required
      AS->>DS: evaluate(decisions) — in-process call (compact state per decision)
      DS-->>AS: decision results (value, confidence, status)
      AS->>AS: CombinationEngine → verdict + reasons
    end
    AS->>LLM: explain: fixed verdict + numbered sources
    LLM-->>AS: answer + cited source ids
    AS->>AS: keep only citations from the retrieved set
    AS-->>Visitor: answer, references, outcome, trace in demo mode
  end
```

Source: [diagrams/ask-flow.mmd](diagrams/ask-flow.mmd)

Order note [R]: the brief's diagram retrieves before understanding [E §5]. We understand first, so the LLM can rewrite the question into better search queries and we can retrieve per sub-question. The brief allows this ("exact architecture is up to the candidate"); the README states it.

**As built:** `assistant`, `knowledge` and `decision` are packages in one Spring Boot process
([ADR-0007](adr/0007-single-module-app.md)), not separate services — "calls" between them above are direct,
synchronous Java method calls (`AskService` holds injected references to `RetrievalService` and
`DecisionPipeline`), not HTTP. There is no gateway and no `/internal/**` routes.

## 1. Understand (LLM)

One `qwen3:8b` call, JSON-schema output via Spring AI `.entity(QuestionPlan.class)` (Ollama structured outputs) [R].

```json
{
  "questionType": "MULTI_CONDITION_DECISION",
  "searchQueries": ["merit scholarship year of study", "merit scholarship minimum GPA", "merit scholarship with other scholarships"],
  "facts": {"yearOfStudy": 2, "gpa": 3.6, "hasSportsScholarship": true},
  "decisions": [
    {"key": "year_ok", "type": "BOOLEAN", "instructions": "Does the student's year of study meet the merit scholarship year requirement?", "query": 0, "facts": ["yearOfStudy"]},
    {"key": "gpa_ok", "type": "BOOLEAN", "instructions": "Does the student's GPA meet the merit scholarship minimum GPA?", "query": 1, "facts": ["gpa"]},
    {"key": "stacking", "type": "CHOICE", "instructions": "How does the policy treat a student who already holds a sports scholarship?",
     "options": {"ALLOWED": "can hold both", "REDUCED": "allowed with a reduced amount", "NOT_ALLOWED": "cannot hold both"}, "query": 2, "facts": ["hasSportsScholarship"]}
  ],
  "combine": {"op": "ALL_OF", "args": ["year_ok", "gpa_ok", {"op": "NOT_EQUALS", "key": "stacking", "value": "NOT_ALLOWED"}]}
}
```

`qwen3:8b` settings [R]:

| Setting | Value | Why |
|---|---|---|
| Thinking | Off (`think: false`, or `/no_think` in the prompt); strip any `<think>…</think>` before parsing | Faster, valid JSON, and the brief says not to expose private chain-of-thought [E §16] |
| Temperature | 0 (understand), 0.2 (explain) | Repeatable plans |
| `num_ctx` | 8192 | Ollama's default window silently truncates long prompts |
| Prompts | **As built**: inline Java text blocks (e.g. `QuestionPlanner.SYSTEM_PROMPT`), not separate versioned files, with synthetic few-shot examples | Reviewable; no real org content in prompts |

**Plan validation (Java)** [R]. Reject the plan when: a decision type is unknown; more than 6 decisions; choice options outside 2–10; score levels outside 3–5 or not distinct; the combine expression references an unknown key; a decision bundles two conditions ("year 2 **and** GPA ≥ 3.5"); a fact is not present in the question text. On rejection, retry once with the validation errors, then fall back to the plain RAG path.

## 2. Classify and route

**As built, this is simpler than planned.** There is no separate System 1 "Classification" call. The same
single `understand` LLM call (`QuestionPlanner`) that decomposes the question also returns `questionType`, picked
from a closed set the prompt gives it (`QuestionPlanner.TYPES`): `DIRECT_INFO`, `PROCEDURAL`, `COMPARISON`,
`POLICY`, `MULTI_CONDITION_DECISION`, `OUT_OF_SCOPE`. Java validates the value is one of these six; there's no
confidence score to be `UNCERTAIN` about, and no cross-check against a second call.

| Question type | Path |
|---|---|
| `POLICY`, `MULTI_CONDITION_DECISION` (and the plan has ≥ 1 decision) | `QuestionPlan.needsDecisions()` is true → decision pipeline (retrieve per condition → System 1 in parallel → combiner → LLM answer) |
| `DIRECT_INFO`, `PROCEDURAL`, `COMPARISON`, `OUT_OF_SCOPE`, or a plan that fails validation twice | Plain RAG path (`AskService`): retrieve → similarity-floor check → LLM answer, or the fixed "not in the knowledge base" reply if nothing clears the floor |

There is no `SUPPORT_STRENGTH` question type and no Score decision type (see the table below) — a comparison or
strength-of-support question is answered by the plain RAG path, not a dedicated Score decision.

## 3. Retrieve per decision

Each search query retrieves its top 1–2 chunks with the org filter ([04-knowledge-rag](04-knowledge-rag.md)). The decision keeps its `SourceRef`s, so citations later point to the clause that drove it.

## 4. Decide (decision pipeline)

```mermaid
flowchart LR
  R["QuestionPlan<br/>orgId + decisions"] --> M{"Missing fact, or<br/>no policy clause<br/>retrieved?"}
  M -->|yes| MF["status MISSING_FACT /<br/>NO_POLICY<br/>(not sent to a model)"]
  M -->|no| P[Route by adapter]
  P --> RULE["Rule adapter<br/>numeric comparisons"]
  P --> S1["System 1 adapter<br/>parallel calls to Laya"]
  RULE --> N[Normalise to DecisionResult]
  S1 -->|answer| N
  S1 -->|"timeout or error after 1 retry"| F["status FAILED"]
  N --> T{"confidence ≥ threshold?"}
  T -->|yes| OK["status DECIDED"]
  T -->|no| U["status UNCERTAIN"]
  OK --> OUT[DecisionResult list]
  U --> OUT
  F --> OUT
  MF --> OUT
```

Source: [diagrams/decision-flow.mmd](diagrams/decision-flow.mmd)

The service never drops a failed or uncertain decision. It returns it with a status, and the combiner decides what that means.

### Decision types → `/v1/systemone`

**Built: Boolean and Choice only** — two of the brief's four examples (§7 asks for "at least two different
types"). Score and Classification were planned but not implemented; there is no `score` wire type sent to Laya
anywhere in the code, and no separate Classification decision (see "Classify and route" above).

| Type | Business purpose (brief §7) | Wire type | Output | Threshold (start, recalibrate) | Combines as |
|---|---|---|---|---|---|
| **Boolean** | "Is the user eligible?" — one condition | 2-option `choice` `{YES, NO}` on Laya (its `noul` type has a label bias) | TRUE / FALSE + probability | P(YES) ≥ 0.70 → TRUE; ≤ 0.30 → FALSE; else UNCERTAIN | leaf in `ALL_OF`, `ANY_OF`, `NOT` |
| **Choice** | "Which policy category applies?" | `choice`, 2–10 options | option key + distribution | top < 0.70, or top two within 0.10 → UNCERTAIN | `EQUALS`, `NOT_EQUALS`, `IN`, or the answer itself |
| ~~Score~~ | "How strongly does the policy support an outcome?" | — not built — | — | — | — |
| ~~Classification~~ | "What type of question is this?" | — not built; `questionType` comes from the same LLM call that plans the decisions, not a separate System 1 call — | — | — | — |

### Compact state per decision [R]

Laya's root checkpoint has a 512-token window (~320 tokens for the state). So each decision gets its own small state, never the whole context:

- `policy`: the best 1–3 sentences from the decision's top chunk, ranked by similarity to the decision's instructions, capped at ~250 tokens.
- `facts`: only the facts this decision lists.

Example request for `gpa_ok` (field names follow the shared Jev/Laya `/v1/systemone` contract; confirm the exact option and level fields against `laya-serve` in the day-1 spike):

```json
{
  "model": "${SYSTEM1_MODEL}",
  "state": {
    "policy": "Merit scholarships are open to students in year 2 or above with a cumulative GPA of at least 3.5.",
    "applicant": {"gpa": 3.6}
  },
  "questions": {
    "gpa_ok": {
      "type": "choice",
      "instructions": "Does the applicant's GPA meet the policy's minimum GPA?",
      "options": {"YES": "meets the minimum", "NO": "does not meet the minimum"}
    }
  }
}
```

### Parallel execution [E §6] + [R]

- `Executors.newVirtualThreadPerTaskExecutor()` + `CompletableFuture.supplyAsync(…).orTimeout(3, SECONDS)` per decision; one retry; join all.
- Decisions that share the same state may go in one multi-question request.
- `StructuredTaskScope` is still a preview API in Java 25, so it is not used.
- Pure numeric comparisons (both operands are extracted numbers) go to the `RuleAdapter` instead of Laya, and are labelled `rule` in the trace.

## 5. Combine (Java)

`CombinationEngine` evaluates a small sealed expression tree — as built, `Ref`, `AllOf`, `AnyOf`, `Not`, `Equals`
(takes a `negated` flag, so this one node covers both `EQUALS` and `NOT_EQUALS`), `In` — with three-valued logic
[E §8] + [R]. No `ScoreAtLeast`: there's no Score decision type to combine (see §4 above).

| Operator | TRUE when | FALSE when | Otherwise |
|---|---|---|---|
| `ALL_OF` | all inputs TRUE | **any** input FALSE (even if others are UNKNOWN) | UNKNOWN |
| `ANY_OF` | any input TRUE | all inputs FALSE | UNKNOWN |
| `NOT` | input FALSE | input TRUE | UNKNOWN |

Verdict mapping:

| Combined result | Cause | Verdict | Outcome |
|---|---|---|---|
| TRUE, confidence ≥ 0.70 | — | `ELIGIBLE` (all conditions met) | `ANSWERED` |
| FALSE, confidence ≥ 0.70 | the deciding input | `NOT_ELIGIBLE` + reason | `ANSWERED` |
| UNKNOWN | a fact is missing | `INSUFFICIENT_INFORMATION` + missing facts; the answer asks for them | `ANSWERED` |
| UNKNOWN | no clause found for a condition | `INSUFFICIENT_INFORMATION` (`NO_POLICY_FOUND`); never decided from general knowledge | `UNANSWERED` |
| any, deciding input UNCERTAIN | low confidence | `NEEDS_REVIEW` | `NEEDS_REVIEW` (dashboard "human review" count) |
| any, deciding input FAILED | Laya down after retry | `UNAVAILABLE`: "I can't evaluate this right now" + the relevant policy text with citations | `NEEDS_REVIEW`, code `DECISION_MODEL_UNAVAILABLE` |

Overall confidence = the minimum confidence of the inputs that determined the result.

## 6. LLM explains

The second `qwen3:8b` call receives the verdict and reasons as **fixed facts**, plus the numbered sources. It returns `{answer, citedSources, answerable}`. Java then:

1. keeps only source ids that were retrieved, and builds references from DB rows;
2. checks the answer does not contradict the verdict (e.g. verdict `NOT_ELIGIBLE` and the text says "you are eligible") → regenerate once, then `NEEDS_REVIEW`;
3. rejects `answerable=true` with no valid citations → `NEEDS_REVIEW`.

## Worked example: the scholarship question

The brief's own multi-decision example [E §6]:

> "I'm a 2nd-year student with a 3.6 GPA and I already have a sports scholarship. Am I eligible for the merit scholarship?"

| Step | Result |
|---|---|
| Classify (System 1) | `MULTI_CONDITION_DECISION`, confidence 0.9 |
| Understand (LLM) | Plan above: facts `yearOfStudy=2`, `gpa=3.6`, `hasSportsScholarship=true`; 3 decisions; `ALL_OF` expression |
| Retrieve | `[S2] Scholarship_Rules.pdf p.4`: "…year 2 or above with a cumulative GPA of at least 3.5." · `[S3] Scholarship_Rules.pdf p.6`: stacking rule |
| Decide (parallel) | `year_ok` = TRUE (0.97, laya) · `gpa_ok` = TRUE (rule: 3.6 ≥ 3.5) · `stacking` = `REDUCED` (0.81, laya) |
| Combine | `ALL_OF(TRUE, TRUE, REDUCED ≠ NOT_ALLOWED → TRUE)` = TRUE, confidence 0.81 ≥ 0.70 → `ELIGIBLE`, condition "amount reduced" |
| Explain | "Yes — you appear eligible for the merit scholarship: you're in year 2 and your 3.6 GPA meets the 3.5 minimum (Scholarship_Rules.pdf — Page 4). Because you already hold a sports scholarship, the merit award is reduced (Scholarship_Rules.pdf — Page 6)." |

Variants used in testing: Q5 (year 1 → `NOT_ELIGIBLE` on `year_ok` alone) and Q6 (no year given → `INSUFFICIENT_INFORMATION`, asks for the year).

## Laya: known limits and mitigations

From the plan's research (§8.1); verify in the day-1 spike [R].

| Limit | Mitigation |
|---|---|
| Small window: 512 tokens on the root checkpoint; 1,024 on `laya-typed-decisions` and multilingual | Compact per-decision state; try the typed-decisions checkpoint via `SYSTEM1_MODEL` |
| Weak zero-shot accuracy (root: 0.362 on its own typed-decisions benchmark) | Measure on a labelled set of 20 decisions on day 1; keep instructions atomic; rule adapter for numeric checks |
| Yes/no (`noul`) label bias | Boolean sent as a 2-option choice |
| Over-confident probabilities | Recalibrate thresholds on the labelled set |
| `score` is the weakest type | Report as strength only |
| CPU latency ~190–460 ms per call (~33 ms on GPU) | Parallel calls; batch decisions that share a state |

An `LlmStructuredAdapter` exists only as a labelled fallback and is **disabled by default**: using the LLM as the decider would undercut [E §8].

## Java shapes — original sketch vs. as built

This was the pre-build sketch; kept for history, with the real shapes next to it. `type` ended up a plain
`String` (`"BOOLEAN"`/`"CHOICE"`), not a 4-value enum, and there's no `ScoreSpec`/`ClassificationSpec` or
`LlmStructuredAdapter` — simpler than planned, not richer.

```java
// --- sketch (not what was built) ---
enum DecisionType { BOOLEAN, CHOICE, SCORE, CLASSIFICATION }
enum DecisionStatus { DECIDED, UNCERTAIN, UNKNOWN, FAILED }

sealed interface DecisionSpec permits BooleanSpec, ChoiceSpec, ScoreSpec, ClassificationSpec {}
record DecisionState(String policyText, Map<String, Object> facts, List<SourceRef> sources) {}
record DecisionTask(String key, DecisionSpec spec, DecisionState state) {}
record DecisionResult(String key, DecisionType type, Object value, double confidence,
                      Map<String, Double> probabilities, DecisionStatus status, String adapter,
                      List<SourceRef> sources, Duration latency) {}

interface DecisionModelPort { List<DecisionResult> evaluate(List<DecisionTask> tasks); }
// adapters: SystemOneHttpAdapter (Laya), RuleAdapter, LlmStructuredAdapter (off by default)

// --- as built: com.decisiondesk.decision.DecisionResult ---
record DecisionResult(String key, String type, Status status, String value, double confidence,
                      String adapter, String detail, List<ChunkHit> sources) {
    enum Status { DECIDED, UNCERTAIN, MISSING_FACT, NO_POLICY, FAILED }
}
// no DecisionModelPort interface; DecisionService calls SystemOneClient or RuleAdapter directly

sealed interface Expr permits AllOf, AnyOf, Not, Equals, NotEquals, In, ScoreAtLeast, Ref {}
```

## Decision trace (demo mode) [R]

Returned with `includeTrace=true` only when the assistant has demo mode on. **Not persisted**: `DecisionTrace` is
built fresh for the one request and returned in that response only; there is no `decision_trace` table (see
[06-database](06-database.md)) and no way to look a past trace up later. It carries:

- question type (System 1 label + LLM cross-check);
- per decision: key, type, adapter (`laya:<checkpoint>` or `rule`), input clause excerpt + facts, value, confidence, status, latency;
- combination expression and verdict;
- stage timings (`understand`, `retrieve`, `decide`, `generate`).

It shows what each component decided and with what confidence, without exposing model reasoning.
