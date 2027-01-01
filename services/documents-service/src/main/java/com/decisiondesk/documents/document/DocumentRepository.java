package com.decisiondesk.documents.document;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Every read is scoped to an organization; no plain findById for callers. */
public interface DocumentRepository extends JpaRepository<Document, UUID> {

    long countByOrganizationId(UUID organizationId);

    boolean existsByOrganizationIdAndSha256(UUID organizationId, String sha256);

    boolean existsByOrganizationIdAndStatus(UUID organizationId, DocumentStatus status);

    Optional<Document> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Document> findAllByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    /** Assistant Service resolves a retrieved chunk's document_id to a filename for citations this way. */
    List<Document> findAllByOrganizationIdAndIdIn(UUID organizationId, Collection<UUID> ids);

    /** On startup: documents left PROCESSING by a stopped instance can never finish; let the admin retry them. */
    @Modifying
    @Query("update Document d set d.status = :failed, d.errorCode = :code where d.status = :processing")
    int failAllWithStatus(DocumentStatus processing, DocumentStatus failed, String code);
}
