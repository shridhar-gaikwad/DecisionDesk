package com.decisiondesk.identity.api;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.identity.application.AccountService;
import com.decisiondesk.identity.application.AccountService.Account;

/** The current user and organization, read from the JWT (needs a valid admin token). */
@RestController
public class MeController {

    private final AccountService accountService;

    public MeController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping("/api/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        Account account = accountService.current(TenantContext.fromJwt(jwt));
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
