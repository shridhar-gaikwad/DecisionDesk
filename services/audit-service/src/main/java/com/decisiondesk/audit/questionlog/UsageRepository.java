package com.decisiondesk.audit.questionlog;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only usage figures from question_log, ported from the monolith's
 * assistant.infrastructure.UsageRepository. Every query is scoped to one organization. */
@Repository
public class UsageRepository {

    private final JdbcClient jdbc;

    public UsageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Totals totals(UUID organizationId, Instant since) {
        return jdbc.sql("""
                SELECT count(*)                                           AS asked,
                       count(*) FILTER (WHERE outcome = 'ANSWERED')       AS answered,
                       count(*) FILTER (WHERE outcome = 'UNANSWERED')     AS unanswered,
                       count(*) FILTER (WHERE outcome = 'NEEDS_REVIEW')   AS needs_review,
                       count(*) FILTER (WHERE outcome = 'ERROR')          AS errors,
                       COALESCE(round(avg(latency_ms) FILTER (WHERE outcome <> 'ERROR')), 0) AS avg_latency_ms
                FROM question_log
                WHERE organization_id = :orgId AND created_at >= :since
                """)
                .param("orgId", organizationId)
                .param("since", Timestamp.from(since))
                .query((rs, rowNum) -> new Totals(rs.getLong("asked"), rs.getLong("answered"),
                        rs.getLong("unanswered"), rs.getLong("needs_review"), rs.getLong("errors"),
                        rs.getLong("avg_latency_ms")))
                .single();
    }

    public List<RecentQuestion> recent(UUID organizationId, Instant since, int limit) {
        return jdbc.sql("""
                SELECT question_text, outcome, jsonb_array_length(citations) AS reference_count, latency_ms, created_at
                FROM question_log
                WHERE organization_id = :orgId AND created_at >= :since
                ORDER BY created_at DESC
                LIMIT :limit
                """)
                .param("orgId", organizationId)
                .param("since", Timestamp.from(since))
                .param("limit", limit)
                .query((rs, rowNum) -> new RecentQuestion(rs.getString("question_text"), rs.getString("outcome"),
                        rs.getInt("reference_count"), rs.getInt("latency_ms"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public record Totals(long asked, long answered, long unanswered, long needsReview, long errors,
            long avgLatencyMs) {
    }

    public record RecentQuestion(String question, String outcome, int referenceCount, int latencyMs,
            Instant askedAt) {
    }
}
