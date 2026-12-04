package com.decisiondesk.identity.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;
import com.decisiondesk.identity.infrastructure.AppUser;
import com.decisiondesk.identity.infrastructure.AppUserRepository;
import com.decisiondesk.identity.infrastructure.Organization;
import com.decisiondesk.identity.infrastructure.OrganizationRepository;

/** The logged-in user and their organization (FR-03). */
@Service
public class AccountService {

    private final AppUserRepository users;
    private final OrganizationRepository organizations;

    public AccountService(AppUserRepository users, OrganizationRepository organizations) {
        this.users = users;
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public Account current(TenantContext tenant) {
        AppUser user = users.findByIdAndOrganizationId(tenant.principalId(), tenant.orgId())
                .orElseThrow(AccountService::loggedOut);
        Organization organization = organizations.findById(tenant.orgId())
                .orElseThrow(AccountService::loggedOut);
        return new Account(user.getId(), user.getEmail(), user.getRole().name(),
                organization.getId(), organization.getName());
    }

    /** A valid token for a user or organization that no longer exists. */
    private static ApiException loggedOut() {
        return new ApiException(ErrorCode.AUTH_TOKEN_INVALID, "Please log in again.");
    }

    public record Account(UUID userId, String email, String role, UUID organizationId, String organizationName) {
    }
}
