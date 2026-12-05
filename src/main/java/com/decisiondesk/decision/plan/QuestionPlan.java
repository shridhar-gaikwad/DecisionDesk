package com.decisiondesk.decision.plan;

import java.util.List;
import java.util.Map;

/**
 * The LLM's structured reading of a visitor question (docs/05-ai-decision-pipeline.md, step 1).
 * It plans; it never decides. {@code combine} is a small expression tree (maps, lists and strings) that
 * {@link com.decisiondesk.decision.combine.Expr#parse(Object)} turns into typed nodes.
 */
public record QuestionPlan(
        String questionType,
        List<String> searchQueries,
        Map<String, Object> facts,
        List<PlannedDecision> decisions,
        Object combine) {

    public static final String MULTI_CONDITION_DECISION = "MULTI_CONDITION_DECISION";
    public static final String POLICY = "POLICY";

    public boolean needsDecisions() {
        return decisions != null && !decisions.isEmpty()
                && (MULTI_CONDITION_DECISION.equals(questionType) || POLICY.equals(questionType));
    }

    /**
     * One atomic condition for System 1. {@code type}: BOOLEAN or CHOICE. {@code query}: index into searchQueries.
     * {@code facts}: names of the facts (from the question) this decision needs.
     */
    public record PlannedDecision(
            String key,
            String type,
            String instructions,
            Map<String, String> options,
            Integer query,
            List<String> facts) {
    }
}
