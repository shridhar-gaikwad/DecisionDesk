package com.decisiondesk.knowledge.infrastructure;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import com.decisiondesk.knowledge.domain.DocumentStatus;

/** Metadata of an uploaded PDF. The id is assigned up front because it names the stored file. */
@Entity
@Table(name = "document")
public class Document implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "original_filename", nullable = false)
    private String originalFilename;

    @Column(name = "storage_path", nullable = false)
    private String storagePath;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "page_count", nullable = false)
    private int pageCount;

    @Column(name = "sha256", nullable = false, columnDefinition = "char(64)")
    private String sha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private DocumentStatus status;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "chunk_count", nullable = false)
    private int chunkCount;

    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private UUID uploadedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Transient
    private boolean isNew = true;

    protected Document() {
        // for JPA
    }

    public Document(UUID id, UUID organizationId, String originalFilename, String storagePath, long sizeBytes,
            int pageCount, String sha256, UUID uploadedBy) {
        this.id = id;
        this.organizationId = organizationId;
        this.originalFilename = originalFilename;
        this.storagePath = storagePath;
        this.sizeBytes = sizeBytes;
        this.pageCount = pageCount;
        this.sha256 = sha256;
        this.uploadedBy = uploadedBy;
        this.status = DocumentStatus.PROCESSING;
        this.createdAt = Instant.now();
    }

    public void markProcessing() {
        status = DocumentStatus.PROCESSING;
        errorCode = null;
        processedAt = null;
    }

    public void markReady(int chunks) {
        status = DocumentStatus.READY;
        chunkCount = chunks;
        errorCode = null;
        processedAt = Instant.now();
    }

    public void markFailed(String code) {
        status = DocumentStatus.FAILED;
        chunkCount = 0;
        errorCode = code;
        processedAt = Instant.now();
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getPageCount() {
        return pageCount;
    }

    public String getSha256() {
        return sha256;
    }

    public DocumentStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getChunkCount() {
        return chunkCount;
    }

    public UUID getUploadedBy() {
        return uploadedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
