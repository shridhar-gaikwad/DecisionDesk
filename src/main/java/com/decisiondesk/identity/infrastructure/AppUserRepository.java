package com.decisiondesk.identity.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    /** Email is unique across all organizations (one account per email). */
    boolean existsByEmail(String email);

    /** Looks up a user to authenticate against. */
    Optional<AppUser> findByEmail(String email);

    /** Tenant-safe lookup: the user must belong to the organization from the token. */
    Optional<AppUser> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
