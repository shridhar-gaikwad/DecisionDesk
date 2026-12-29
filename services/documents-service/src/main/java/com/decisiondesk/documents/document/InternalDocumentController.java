package com.decisiondesk.documents.document;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service only (not routed through the gateway): Ingestion & RAG Service reports processing
 * results here, and Assistant Service checks whether an org has anything ready before running the AI pipeline.
 * Reachable only because this service is not published outside the compose network.
 */
@RestController
@RequestMapping("/internal/documents")
public class InternalDocumentController {

    private final DocumentRepository documents;

    public InternalDocumentController(DocumentRepository documents) {
        this.documents = documents;
    }

    @PostMapping("/{id}/status")
    public ResponseEntity<Void> reportStatus(@PathVariable UUID id, @RequestBody StatusReport report) {
        return documents.findById(id).map(document -> {
            switch (report.status()) {
                case READY -> document.markReady(report.chunkCount());
                case FAILED -> document.markFailed(report.errorCode());
                case PROCESSING -> document.markProcessing();
            }
            documents.save(document);
            return ResponseEntity.ok().<Void>build();
        }).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/ready")
    public HasReadyResponse hasReady(@RequestParam UUID organizationId) {
        return new HasReadyResponse(documents.existsByOrganizationIdAndStatus(organizationId, DocumentStatus.READY));
    }

    public record StatusReport(DocumentStatus status, int chunkCount, String errorCode) {
    }

    public record HasReadyResponse(boolean hasReadyDocuments) {
    }
}
