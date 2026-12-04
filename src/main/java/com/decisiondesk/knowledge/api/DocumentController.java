package com.decisiondesk.knowledge.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.knowledge.application.DocumentService;
import com.decisiondesk.knowledge.domain.DocumentStatus;
import com.decisiondesk.knowledge.infrastructure.Document;

/** Admin knowledge base: the organization comes from the JWT only. */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    /** 202: the PDF is valid and stored; text extraction and embedding continue in the background. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@AuthenticationPrincipal Jwt jwt,
            @RequestParam("file") MultipartFile file) {
        TenantContext tenant = TenantContext.fromJwt(jwt);
        Document document = service.upload(tenant, file);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new UploadResponse(DocumentView.of(document), limits(tenant)));
    }

    @GetMapping
    public ListResponse list(@AuthenticationPrincipal Jwt jwt) {
        List<DocumentView> views = service.list(TenantContext.fromJwt(jwt)).stream().map(DocumentView::of).toList();
        return new ListResponse(views, new Limits(views.size(), service.maxDocuments()));
    }

    @GetMapping("/{id}")
    public DocumentView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return DocumentView.of(service.get(TenantContext.fromJwt(jwt), id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.delete(TenantContext.fromJwt(jwt), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/reprocess")
    public ResponseEntity<DocumentView> reprocess(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Document document = service.reprocess(TenantContext.fromJwt(jwt), id);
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
