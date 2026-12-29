package com.decisiondesk.documents.identity;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.decisiondesk.documents.security.TenantContext;
import com.decisiondesk.documents.web.ApiException;
import com.decisiondesk.documents.web.ErrorCode;

/** The logged-in user and their organization. */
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
        AppUser user = users.findByIdAndOrganizationId(tenant.userId(), tenant.orgId())
                .orElseThrow(AccountService::loggedOut);
        Organization organization = organizations.findById(tenant.orgId())
                .orElseThrow(AccountService::loggedOut);
        return new Account(user.getId(), user.getEmail(), user.getRole().name(),
                organization.getId(), organization.getName());
    }

    private static ApiException loggedOut() {
        return new ApiException(ErrorCode.AUTH_TOKEN_INVALID, "Please log in again.");
    }

    public record Account(UUID userId, String email, String role, UUID organizationId, String organizationName) {
    }
}
