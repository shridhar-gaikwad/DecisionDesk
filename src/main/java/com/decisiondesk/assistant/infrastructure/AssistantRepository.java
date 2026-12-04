package com.decisiondesk.assistant.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.decisiondesk.assistant.domain.AssistantStatus;

public interface AssistantRepository extends JpaRepository<Assistant, UUID> {

    Optional<Assistant> findByOrganizationId(UUID organizationId);

    /** Visitor access: the token's hash must match an ACTIVE assistant. */
    Optional<Assistant> findByTokenHashAndStatus(String tokenHash, AssistantStatus status);
}
