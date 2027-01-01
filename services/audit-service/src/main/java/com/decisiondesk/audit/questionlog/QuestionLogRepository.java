package com.decisiondesk.audit.questionlog;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

import com.decisiondesk.audit.questionlog.QuestionLogRequest.Citation;

/** Ported from the monolith's assistant.infrastructure.QuestionLogRepository. Question text is
 * truncated; no visitor identity is ever stored. */
@Repository
public class QuestionLogRepository {

    private static final int MAX_STORED_QUESTION = 500;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public QuestionLogRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void insert(UUID organizationId, UUID assistantId, String sessionId, String question,
            AnswerOutcome outcome, List<Citation> citations, Double bestSimilarity, int latencyMs) {
        String stored = question.length() > MAX_STORED_QUESTION ? question.substring(0, MAX_STORED_QUESTION) : question;
        jdbc.sql("""
                INSERT INTO question_log
                    (id, organization_id, assistant_id, session_id, question_text, outcome, citations,
                     best_similarity, latency_ms)
                VALUES (:id, :orgId, :assistantId, :sessionId, :question, :outcome, CAST(:citations AS jsonb),
                        :bestSimilarity, :latencyMs)
                """)
                .param("id", UUID.randomUUID())
                .param("orgId", organizationId)
                .param("assistantId", assistantId)
                .param("sessionId", sessionId)
                .param("question", stored)
                .param("outcome", outcome.name())
                .param("citations", json.writeValueAsString(citations == null ? List.of() : citations))
                .param("bestSimilarity", bestSimilarity)
                .param("latencyMs", latencyMs)
                .update();
    }
}
