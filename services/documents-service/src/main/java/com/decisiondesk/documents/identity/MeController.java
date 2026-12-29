package com.decisiondesk.documents.identity;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.documents.identity.AccountService.Account;
import com.decisiondesk.documents.security.CurrentTenant;

/** The current user and organization, resolved from the gateway-forwarded tenant headers. */
@RestController
public class MeController {

    private final AccountService accountService;
    private final CurrentTenant currentTenant;

    public MeController(AccountService accountService, CurrentTenant currentTenant) {
        this.accountService = accountService;
        this.currentTenant = currentTenant;
    }

    @GetMapping("/api/me")
    public MeResponse me() {
        Account account = accountService.current(currentTenant.get());
        return new MeResponse(
                new UserView(account.userId(), account.email(), account.role()),
                new OrganizationView(account.organizationId(), account.organizationName()));
    }

    public record MeResponse(UserView user, OrganizationView organization) {
    }

    public record UserView(UUID id, String email, String role) {
    }

    public record OrganizationView(UUID id, String name) {
    }
}
