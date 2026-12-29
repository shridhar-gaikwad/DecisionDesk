package com.decisiondesk.documents.document;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.decisiondesk.documents.security.CurrentTenant;
import com.decisiondesk.documents.security.TenantContext;

/** Admin knowledge base: the organization comes from the gateway-forwarded tenant headers only. */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService service;
    private final CurrentTenant currentTenant;

    public DocumentController(DocumentService service, CurrentTenant currentTenant) {
        this.service = service;
        this.currentTenant = currentTenant;
    }

    /** 202: the PDF is valid and stored; text extraction and embedding continue in Ingestion & RAG Service. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file) {
        TenantContext tenant = currentTenant.get();
        Document document = service.upload(tenant, file);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new UploadResponse(DocumentView.of(document), limits(tenant)));
    }

    @GetMapping
    public ListResponse list() {
        TenantContext tenant = currentTenant.get();
        List<DocumentView> views = service.list(tenant).stream().map(DocumentView::of).toList();
        return new ListResponse(views, new Limits(views.size(), service.maxDocuments()));
    }

    @GetMapping("/{id}")
    public DocumentView get(@PathVariable UUID id) {
        return DocumentView.of(service.get(currentTenant.get(), id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(currentTenant.get(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/reprocess")
    public ResponseEntity<DocumentView> reprocess(@PathVariable UUID id) {
        Document document = service.reprocess(currentTenant.get(), id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DocumentView.of(document));
    }

    private Limits limits(TenantContext tenant) {
        return new Limits(service.list(tenant).size(), service.maxDocuments());
    }

    public record DocumentView(UUID id, String filename, long sizeBytes, int pageCount, DocumentStatus status,
            String errorCode, int chunkCount, Instant createdAt, Instant processedAt) {

        static DocumentView of(Document d) {
            return new DocumentView(d.getId(), d.getOriginalFilename(), d.getSizeBytes(), d.getPageCount(),
                    d.getStatus(), d.getErrorCode(), d.getChunkCount(), d.getCreatedAt(), d.getProcessedAt());
        }
    }

    public record Limits(int documentsUsed, int documentsMax) {
    }

    public record UploadResponse(DocumentView document, Limits limits) {
    }

    public record ListResponse(List<DocumentView> documents, Limits limits) {
    }
}
