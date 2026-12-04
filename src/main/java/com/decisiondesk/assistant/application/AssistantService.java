package com.decisiondesk.assistant.application;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

import com.decisiondesk.assistant.domain.AssistantStatus;
import com.decisiondesk.assistant.infrastructure.Assistant;
import com.decisiondesk.assistant.infrastructure.AssistantRepository;
import com.decisiondesk.common.security.TenantContext;
import com.decisiondesk.common.security.TenantContext.PrincipalType;
import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;
import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.identity.infrastructure.OrganizationRepository;

/**
 * One public assistant per organization (docs/03-multi-tenancy.md). Admin methods take the tenant from the JWT;
 * {@link #resolve(String)} turns a visitor's token into the assistant's tenant, never trusting anything else.
 */
@Service
public class AssistantService {

    private static final int MAX_DISPLAY_NAME = 80;
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private final AssistantRepository assistants;
    private final OrganizationRepository organizations;
    private final AssistantTokens tokens;
    private final TransactionTemplate transaction;
    private final String publicBaseUrl;
    private final String defaultWelcomeMessage;

    public AssistantService(AssistantRepository assistants, OrganizationRepository organizations,
            AssistantTokens tokens, PlatformTransactionManager transactionManager, DecisionDeskProperties properties) {
        this.assistants = assistants;
        this.organizations = organizations;
        this.tokens = tokens;
        this.transaction = new TransactionTemplate(transactionManager);
        this.publicBaseUrl = stripTrailingSlash(properties.assistant().publicBaseUrl());
        this.defaultWelcomeMessage = properties.assistant().defaultWelcomeMessage();
    }

    /** The organization's assistant, created with defaults on first access (GET /api/assistant). */
    public AssistantDetails current(TenantContext tenant) {
        Assistant assistant = transaction.execute(status -> assistants.findByOrganizationId(tenant.orgId()).orElse(null));
        if (assistant == null) {
            assistant = create(tenant.orgId());
        }
        return details(assistant);
    }

    public AssistantDetails update(TenantContext tenant, String displayName, String welcomeMessage, Boolean demoMode) {
        current(tenant); // make sure it exists
        Assistant assistant = transaction.execute(status -> {
            Assistant found = assistants.findByOrganizationId(tenant.orgId()).orElseThrow();
            found.updateSettings(trimToNull(displayName), trimToNull(welcomeMessage), demoMode);
            return assistants.saveAndFlush(found);
        });
        return details(assistant);
    }

    /** New token; the old URL and embed code stop working immediately. */
    public AssistantDetails regenerateToken(TenantContext tenant) {
        current(tenant);
        Assistant assistant = transaction.execute(status -> {
            Assistant found = assistants.findByOrganizationId(tenant.orgId()).orElseThrow();
            found.rotateToken(tokens.store(tokens.newToken()));
            return assistants.saveAndFlush(found);
        });
        log.info("Assistant token regenerated: orgId={}, assistantId={}", tenant.orgId(), assistant.getId());
        return details(assistant);
    }

    public EmbedCode embedCode(TenantContext tenant) {
        AssistantDetails details = current(tenant);
        String url = details.assistantUrl();
        String iframe = "<iframe src=\"" + HtmlUtils.htmlEscape(url) + "\" width=\"380\" height=\"560\""
                + " style=\"border:0\" title=\"" + HtmlUtils.htmlEscape(details.assistant().getDisplayName()) + "\""
                + " allow=\"clipboard-write\"></iframe>";
        return new EmbedCode(url, iframe);
    }

    /** Visitor access: an ACTIVE assistant whose token hash matches, else ASSISTANT_TOKEN_INVALID. */
    public Assistant resolve(String token) {
        if (!AssistantTokens.looksValid(token)) {
            throw invalidToken();
        }
        return transaction.execute(status -> assistants
                .findByTokenHashAndStatus(AssistantTokens.hash(token), AssistantStatus.ACTIVE)
                .orElseThrow(AssistantService::invalidToken));
    }

    /** Tenant for visitor requests: organization and assistant come from the token lookup only. */
    public TenantContext tenantFor(Assistant assistant) {
        return new TenantContext(assistant.getOrganizationId(), assistant.getId(), PrincipalType.ASSISTANT);
    }

    private Assistant create(UUID orgId) {
        String orgName = organizations.findById(orgId).map(o -> o.getName()).orElse("Our");
        String displayName = truncate(orgName + " Assistant", MAX_DISPLAY_NAME);
        try {
            return transaction.execute(status -> assistants.saveAndFlush(new Assistant(UUID.randomUUID(), orgId,
                    displayName, defaultWelcomeMessage, tokens.store(tokens.newToken()))));
        } catch (DataIntegrityViolationException ex) {
            // created concurrently by another request: use that one
            return transaction.execute(status -> assistants.findByOrganizationId(orgId).orElseThrow(() -> ex));
        }
    }

    private AssistantDetails details(Assistant assistant) {
        String token = tokens.decrypt(assistant.getTokenCiphertext());
        return new AssistantDetails(assistant, publicBaseUrl + "/a/" + token);
    }

    private static ApiException invalidToken() {
        return new ApiException(ErrorCode.ASSISTANT_TOKEN_INVALID, "This assistant link is no longer valid.");
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public record AssistantDetails(Assistant assistant, String assistantUrl) {
    }

    public record EmbedCode(String assistantUrl, String iframe) {
    }
}
