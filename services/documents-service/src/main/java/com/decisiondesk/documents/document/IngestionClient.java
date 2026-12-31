package com.decisiondesk.documents.document;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.decisiondesk.documents.config.DocumentsProperties;

/**
 * Hands a stored PDF off to Ingestion & RAG Service for extraction/chunking/embedding. That service reads the
 * file itself from the volume both containers mount (storagePath is relative to each one's own root), then
 * calls back POST /internal/documents/{id}/status on this service when it finishes.
 */
@Component
public class IngestionClient {

    private static final Logger log = LoggerFactory.getLogger(IngestionClient.class);

    private final RestClient restClient;

    public IngestionClient(DocumentsProperties properties) {
        this.restClient = RestClient.create(properties.ingestionServiceUrl());
    }

    /** Fire-and-forget hand-off: Ingestion replies 202 immediately and processes in the background. */
    public boolean submit(UUID organizationId, UUID documentId, String storagePath, String originalFilename) {
        try {
            restClient.post()
                    .uri("/internal/ingest")
                    .body(new IngestRequest(documentId, organizationId, storagePath, originalFilename))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception ex) {
            log.warn("Ingestion & RAG Service did not accept documentId={}: {}", documentId, ex.getMessage());
            return false;
        }
    }

    /** originalFilename is passed through because the embedded text is tagged "{filename} — p.{n}: …" and
     * Ingestion has no direct access to Documents Service's own tables. */
    public record IngestRequest(UUID documentId, UUID organizationId, String storagePath, String originalFilename) {
    }
}
