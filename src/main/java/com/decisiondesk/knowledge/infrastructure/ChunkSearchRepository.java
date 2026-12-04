package com.decisiondesk.knowledge.infrastructure;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.pgvector.PGvector;

/**
 * Hybrid search over one organization's chunks (docs/04-knowledge-rag.md): a vector branch (cosine distance,
 * HNSW) and a full-text branch (websearch_to_tsquery, GIN), fused with Reciprocal Rank Fusion.
 * Every branch carries the tenant filter as a fixed clause; only READY documents are searched.
 */
@Repository
public class ChunkSearchRepository {

    private static final String SQL = """
            WITH vec AS (
                SELECT c.id,
                       row_number() OVER (ORDER BY c.embedding <=> :embedding) AS rnk
                FROM document_chunk c
                JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id
                WHERE c.organization_id = :orgId AND d.status = 'READY'
                ORDER BY c.embedding <=> :embedding
                LIMIT :candidates
            ),
            fts AS (
                SELECT c.id,
                       row_number() OVER (ORDER BY ts_rank(c.content_tsv, q) DESC) AS rnk
                FROM document_chunk c
                JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id,
                     websearch_to_tsquery('english', :queryText) AS q
                WHERE c.organization_id = :orgId AND d.status = 'READY' AND c.content_tsv @@ q
                ORDER BY ts_rank(c.content_tsv, q) DESC
                LIMIT :candidates
            )
            SELECT c.id, c.document_id, d.original_filename, c.page_number, c.chunk_index, c.content,
                   1 - (c.embedding <=> :embedding) AS similarity,
                   v.rnk AS vector_rank,
                   f.rnk AS text_rank,
                   COALESCE(1.0 / (:rrfK + v.rnk), 0) + COALESCE(1.0 / (:rrfK + f.rnk), 0) AS rrf
            FROM document_chunk c
            JOIN document d ON d.id = c.document_id AND d.organization_id = c.organization_id
            LEFT JOIN vec v ON v.id = c.id
            LEFT JOIN fts f ON f.id = c.id
            WHERE c.organization_id = :orgId AND (v.id IS NOT NULL OR f.id IS NOT NULL)
            ORDER BY rrf DESC, similarity DESC
            LIMIT :limit
            """;

    private final JdbcClient jdbc;

    public ChunkSearchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<ChunkHit> search(UUID organizationId, float[] queryEmbedding, String queryText, int candidates,
            int rrfK, int limit) {
        return jdbc.sql(SQL)
                .param("orgId", organizationId)
                .param("embedding", new PGvector(queryEmbedding))
                .param("queryText", queryText)
                .param("candidates", candidates)
                .param("rrfK", rrfK)
                .param("limit", limit)
                .query((rs, rowNum) -> new ChunkHit(
                        rs.getObject("id", UUID.class),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("original_filename"),
                        rs.getInt("page_number"),
                        rs.getInt("chunk_index"),
                        rs.getString("content"),
                        rs.getDouble("similarity"),
                        rank(rs.getObject("vector_rank")),
                        rank(rs.getObject("text_rank")),
                        rs.getDouble("rrf")))
                .list();
    }

    /** row_number() is bigint; null when the branch did not return the chunk. */
    private static Integer rank(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    /** One fused search result; ranks are null when the chunk was not found by that branch. */
    public record ChunkHit(UUID chunkId, UUID documentId, String filename, int pageNumber, int chunkIndex,
            String content, double similarity, Integer vectorRank, Integer textRank, double rrfScore) {
    }
}
