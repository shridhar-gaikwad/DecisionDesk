# ADR-0004: Laya as the System 1 decision model

- **Status:** Accepted
- **Date:** 2026-12-03
- **Label:** [C] Constraint (Laya); adapter design [R]
- **Plan reference:** §3 D14; §8; §9

## Context

The brief requires meaningful use of both generative AI and structured decision-making, and names "a System 1 model such as Laya, TypeSafe Jev, or another suitable technology" [E §6]. Decisions must be typed (Choice / Boolean / Score / Classification, at least two) [E §7] and combined by application logic, not a prompt [E §8].

Per the plan's research (§8.1): **Jev** is hosted and proprietary, with gated access. **Laya** has open weights (Apache 2.0, ModernBERT-based, 421M parameters) and runs locally with `laya-serve`. Both expose the same `POST /v1/systemone` contract (state + typed questions → typed answers with probabilities).

## Decision

- Run **Laya** locally with `laya-serve` in Docker Compose.
- `decision-service` implements a `DecisionModelPort` with a **`SystemOneHttpAdapter`** written against the shared `/v1/systemone` contract. Base URL, model/checkpoint and key are config (`SYSTEM1_BASE_URL`, `SYSTEM1_MODEL`), so Jev can be swapped in without code changes.
- A **`RuleAdapter`** handles pure numeric comparisons of extracted values (e.g. `3.6 ≥ 3.5`). It complements System 1; it is not presented as the System 1 model.
- An `LlmStructuredAdapter` exists only as a labelled fallback, **disabled by default**.
- Type mapping: Boolean → 2-option `choice` (Laya's `noul` has a label bias); Choice → `choice`; Score → `score`; Classification → `choice` over fixed categories.

## Alternatives considered

| Option | Why not |
|---|---|
| TypeSafe Jev (hosted) | Access may be gated; external data processing; conflicts with the free-local-models constraint. Kept as a config swap |
| Rules only | Probably not "System 1" in the brief's sense; cannot read policy language |
| LLM as classifier | Undercuts [E §8] ("not everything through the LLM") |

## Consequences

- **Positive:** free and local; decision data never leaves the host; fast (~33 ms GPU, ~190–460 ms CPU per call); calibrated probabilities make confidence thresholds possible.
- **Negative:** small context (512 tokens on the root checkpoint, ~320 for the state; 1,024 on `laya-typed-decisions` / multilingual); weak zero-shot accuracy (root 0.362 on its own benchmark); over-confident probabilities; `score` is its weakest type.
- **Mitigations:** compact per-decision state (best 1–3 sentences + only the needed facts); atomic instructions; day-1 spike measuring 20 labelled decisions; try the typed-decisions checkpoint; recalibrate thresholds; Score never the sole basis of a verdict.
- **Open item:** confirm the exact request fields for choice options and score levels, the health endpoint, and the bind-address flag against `laya-serve` in the spike.

## Amendment (2026-12-06)

As built, this decision came out simpler than planned:

- **Boolean and Choice only.** Score and Classification were never implemented — no `score` wire type is ever
  sent to Laya, and there's no separate System 1 classification call (`questionType` comes from the same LLM
  call that plans the decisions). Boolean + Choice still satisfies the brief's "at least two" [E §7].
- **No `DecisionModelPort` interface.** `DecisionService` (`com.decisiondesk.decision.system1`) calls
  **`SystemOneClient`** and **`RuleAdapter`** directly; the port/adapter abstraction here was never built.
- **No `LlmStructuredAdapter`.** The disabled-by-default fallback was never added.

See [docs/05-ai-decision-pipeline.md §4](../05-ai-decision-pipeline.md#4-decide-decision-pipeline) and
[docs/STATUS-AND-RUNBOOK.md §1.12](../STATUS-AND-RUNBOOK.md) for the full detail.
