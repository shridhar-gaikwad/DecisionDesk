package com.decisiondesk.decision;

import java.util.List;
import java.util.Map;

/**
 * What the pipeline did, returned only when the caller asks for it (FR-22, demo mode). No chain-of-thought:
 * only the plan, each decision's status and confidence, the verdict and stage timings.
 */
public record DecisionTrace(
        String path,
        String questionType,
        Map<String, Object> facts,
        List<Step> decisions,
        Object combine,
        String verdict,
        List<String> reasons,
        Map<String, Long> stageMs) {

    public record Step(String key, String type, String instructions, String status, String value,
            double confidence, String adapter, String detail, List<String> sources) {
    }
}
