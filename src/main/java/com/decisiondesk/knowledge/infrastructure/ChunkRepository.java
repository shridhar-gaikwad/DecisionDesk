package com.decisiondesk.knowledge.infrastructure;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.pgvector.PGvector;

/**
 * Writes chunks with explicit SQL (ADR-0002): the embedding goes into the pgvector column,
 * and PostgreSQL derives the full-text column, so both semantic and keyword search work later.
 */
@Repository
public class ChunkRepository {

    private final JdbcClient jdbc;

    public ChunkRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void deleteByDocument(UUID organizationId, UUID documentId) {
        jdbc.sql("DELETE FROM document_chunk WHERE organization_id = :orgId AND document_id = :documentId")
                .param("orgId", organizationId)
                .param("documentId", documentId)
                .update();
    }

    public void insertAll(UUID organizationId, UUID documentId, String embeddingModel, List<NewChunk> chunks) {
        for (NewChunk chunk : chunks) {
            jdbc.sql("""
                    INSERT INTO document_chunk
                        (id, organization_id, document_id, page_number, chunk_index, content,
                         embedding, embedding_model, token_count)
                    VALUES
                        (:id, :orgId, :documentId, :page, :index, :content,
                         :embedding, :model, :tokens)
                    """)
                    .param("id", UUID.randomUUID())
                    .param("orgId", organizationId)
                    .param("documentId", documentId)
                    .param("page", chunk.pageNumber())
                    .param("index", chunk.chunkIndex())
                    .param("content", chunk.content())
                    .param("embedding", new PGvector(chunk.embedding()))
                    .param("model", embeddingModel)
                    .param("tokens", chunk.tokenCount())
                    .update();
        }
    }

    public record NewChunk(int pageNumber, int chunkIndex, String content, int tokenCount, float[] embedding) {
    }
}
