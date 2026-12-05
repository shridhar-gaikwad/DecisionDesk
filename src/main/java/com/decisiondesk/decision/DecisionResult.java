package com.decisiondesk.decision;

import java.util.List;

import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository.ChunkHit;

/**
 * One decision as the combiner sees it. Never dropped: failed or uncertain decisions keep their status (docs/05 §4).
 *
 * @param value      DECIDED only: TRUE / FALSE for a BOOLEAN, the option key for a CHOICE
 * @param confidence probability of {@code value} (rule decisions: 1.0)
 * @param adapter    "system1", "rule" or "none"
 * @param detail     short reason for a non-DECIDED status (missing facts, error text)
 * @param sources    the chunks the decision was made from (citations point here)
 */
public record DecisionResult(
        String key,
        String type,
        Status status,
        String value,
        double confidence,
        String adapter,
        String detail,
        List<ChunkHit> sources) {

    public enum Status {
        DECIDED,
        UNCERTAIN,
        /** a fact the decision needs was not stated by the visitor */
        MISSING_FACT,
        /** no policy text was retrieved for the condition */
        NO_POLICY,
        /** System 1 timed out or failed after the retry */
        FAILED
    }

    public static DecisionResult notDecided(String key, String type, Status status, String detail,
            List<ChunkHit> sources) {
        return new DecisionResult(key, type, status, null, 0.0, "none", detail, sources);
    }
}
