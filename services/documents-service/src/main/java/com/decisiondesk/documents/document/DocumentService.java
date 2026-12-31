package com.decisiondesk.documents.document;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.decisiondesk.documents.config.DocumentsProperties;
import com.decisiondesk.documents.security.TenantContext;
import com.decisiondesk.documents.web.ApiException;
import com.decisiondesk.documents.web.ErrorCode;

/**
 * Upload, list, delete and reprocess an organization's PDFs. Validation runs before anything is stored;
 * the per-organization limit is enforced under an advisory lock so two parallel uploads cannot both pass it.
 * Extraction/chunking/embedding themselves happen in Ingestion & RAG Service, handed off after the row commits.
 */
@Service
public class DocumentService {

    private final DocumentRepository documents;
    private final FileStorage storage;
    private final PdfValidator validator;
    private final IngestionClient ingestion;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final int maxDocuments;

    public DocumentService(DocumentRepository documents, FileStorage storage, PdfValidator validator,
            IngestionClient ingestion, JdbcClient jdbc, PlatformTransactionManager transactionManager,
            DocumentsProperties properties) {
        this.documents = documents;
        this.storage = storage;
        this.validator = validator;
        this.ingestion = ingestion;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.maxDocuments = properties.maxDocumentsPerOrg();
    }

    public Document upload(TenantContext tenant, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(ErrorCode.PDF_EMPTY, "Choose a PDF file to upload.");
        }
        String filename = displayName(file.getOriginalFilename());
        byte[] content = bytes(file);
        int pages = validator.validate(filename, content);
        String sha256 = sha256(content);

        UUID orgId = tenant.orgId();
        UUID documentId = UUID.randomUUID();
        String storagePath = storage.pathFor(orgId, documentId);

        Document saved = transaction.execute(status -> {
            lockOrganization(orgId);
            if (documents.countByOrganizationId(orgId) >= maxDocuments) {
                throw new ApiException(ErrorCode.DOCUMENT_LIMIT_REACHED,
                        "You've reached " + maxDocuments + " documents. Delete one to upload another.");
            }
            if (documents.existsByOrganizationIdAndSha256(orgId, sha256)) {
                throw new ApiException(ErrorCode.DOCUMENT_DUPLICATE, filename + " has already been uploaded.");
            }
            storage.write(storagePath, content);
            try {
                return documents.saveAndFlush(new Document(documentId, orgId, filename, storagePath, content.length,
                        pages, sha256, tenant.userId()));
            } catch (DataIntegrityViolationException ex) {
                storage.deleteQuietly(storagePath);
                throw new ApiException(ErrorCode.DOCUMENT_DUPLICATE, filename + " has already been uploaded.");
            } catch (RuntimeException ex) {
                storage.deleteQuietly(storagePath);
                throw ex;
            }
        });

        if (!ingestion.submit(orgId, documentId, storagePath, filename)) {
            transaction.executeWithoutResult(status -> {
                Document current = documents.findByIdAndOrganizationId(documentId, orgId).orElseThrow();
                current.markFailed("INGESTION_UNAVAILABLE");
                documents.save(current);
            });
        }
        return saved;
    }

    public List<Document> list(TenantContext tenant) {
        return documents.findAllByOrganizationIdOrderByCreatedAtDesc(tenant.orgId());
    }

    /** Used by Assistant Service (via the internal controller) to skip the AI pipeline when there's nothing to answer from. */
    public boolean hasReadyDocuments(UUID organizationId) {
        return documents.existsByOrganizationIdAndStatus(organizationId, DocumentStatus.READY);
    }

    public Document get(TenantContext tenant, UUID documentId) {
        return documents.findByIdAndOrganizationId(documentId, tenant.orgId())
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND, "Document not found."));
    }

    public void delete(TenantContext tenant, UUID documentId) {
        String storagePath = transaction.execute(status -> {
            Document document = get(tenant, documentId);
            documents.delete(document);
            return document.getStoragePath();
        });
        storage.deleteQuietly(storagePath);
    }

    public Document reprocess(TenantContext tenant, UUID documentId) {
        Document document = transaction.execute(status -> {
            Document current = get(tenant, documentId);
            if (current.getStatus() == DocumentStatus.PROCESSING) {
                throw new ApiException(ErrorCode.DOCUMENT_STATE_CONFLICT,
                        current.getOriginalFilename() + " is already being processed.");
            }
            current.markProcessing();
            return current;
        });
        ingestion.submit(tenant.orgId(), documentId, document.getStoragePath(), document.getOriginalFilename());
        return document;
    }

    public int maxDocuments() {
        return maxDocuments;
    }

    private void lockOrganization(UUID orgId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:org, 0))")
                .param("org", orgId.toString())
                .query()
                .listOfRows();
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.PDF_INVALID, "The upload could not be read; please try again.");
        }
    }

    private static String displayName(String original) {
        if (original == null || original.isBlank()) {
            return "document.pdf";
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            return "document.pdf";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
