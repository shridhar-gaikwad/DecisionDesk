package com.decisiondesk.audit.questionlog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Body of POST /internal/question-log, sent by Assistant Service once per answered question.
 * organizationId/assistantId are plain UUIDs, not validated against Documents Service here: this
 * is a best-effort log, not a system of record for identity (see QuestionLogRepository). */
public record QuestionLogRequest(
        @NotNull UUID organizationId,
        @NotNull UUID assistantId,
        String sessionId,
        @NotBlank String question,
        @NotNull AnswerOutcome outcome,
        @Valid List<Citation> citations,
        Double bestSimilarity,
        int latencyMs) {

    public record Citation(String document, int page) {
    }
}
