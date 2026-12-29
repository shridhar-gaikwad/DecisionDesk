package com.decisiondesk.documents.assistant;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AssistantRepository extends JpaRepository<Assistant, UUID> {

    Optional<Assistant> findByOrganizationId(UUID organizationId);

    Optional<Assistant> findByTokenHashAndStatus(String tokenHash, AssistantStatus status);
}
