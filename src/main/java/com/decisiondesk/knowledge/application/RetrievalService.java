package com.decisiondesk.knowledge.application;

import java.util.List;
import java.util.UUID;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository;
import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository.ChunkHit;

/**
 * Finds the chunks of one organization's knowledge base that best match a question (hybrid vector + keyword).
 * Retrieval guard (docs/04-knowledge-rag.md): if the best vector match is below the similarity floor,
 * nothing is returned and the caller answers "not in the knowledge base" without calling the LLM.
 */
@Service
public class RetrievalService {

    private final ChunkSearchRepository search;
    private final EmbeddingModel embeddingModel;
    private final DecisionDeskProperties properties;

    public RetrievalService(ChunkSearchRepository search, EmbeddingModel embeddingModel,
            DecisionDeskProperties properties) {
        this.search = search;
        this.embeddingModel = embeddingModel;
        this.properties = properties;
    }

    public Retrieval retrieve(UUID organizationId, String question) {
        DecisionDeskProperties.Rag rag = properties.rag();
        float[] queryEmbedding = embeddingModel.embed(properties.embedding().queryPrefix() + question);
        List<ChunkHit> hits = search.search(organizationId, queryEmbedding, question, rag.candidatesPerBranch(),
                rag.rrfK(), rag.topK());

        double bestSimilarity = hits.stream().mapToDouble(ChunkHit::similarity).max().orElse(0);
        if (bestSimilarity < rag.similarityFloor()) {
            return new Retrieval(List.of(), bestSimilarity);
        }
        // Keep vector matches above the floor, and exact keyword matches (names, codes, numbers) even if lower.
        List<ChunkHit> relevant = hits.stream()
                .filter(hit -> hit.similarity() >= rag.similarityFloor() || hit.textRank() != null)
                .toList();
        return new Retrieval(relevant, bestSimilarity);
    }

    /** Chunks in fused order; empty when the knowledge base does not cover the question. */
    public record Retrieval(List<ChunkHit> chunks, double bestSimilarity) {

        public boolean isEmpty() {
            return chunks.isEmpty();
        }
    }
}
