package com.decisiondesk.assistant.api;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.assistant.application.AssistantService;
import com.decisiondesk.assistant.application.AssistantService.AssistantDetails;
import com.decisiondesk.assistant.application.AssistantService.EmbedCode;
import com.decisiondesk.assistant.domain.AssistantStatus;
import com.decisiondesk.assistant.infrastructure.Assistant;
import com.decisiondesk.common.security.TenantContext;

/** Admin view of the organization's assistant (JWT; tenant from the token only). */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    private final AssistantService service;

    public AssistantController(AssistantService service) {
        this.service = service;
    }

    /** Assistant settings and public URL; created on first call. */
    @GetMapping
    public AssistantView get(@AuthenticationPrincipal Jwt jwt) {
        return AssistantView.of(service.current(TenantContext.fromJwt(jwt)));
    }

    @PatchMapping
    public AssistantView update(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateRequest request) {
        return AssistantView.of(service.update(TenantContext.fromJwt(jwt), request.displayName(),
                request.welcomeMessage(), request.demoMode()));
    }

    /** New URL; the old URL and embed code stop working at once. */
    @PostMapping("/regenerate-token")
    public AssistantView regenerateToken(@AuthenticationPrincipal Jwt jwt) {
        return AssistantView.of(service.regenerateToken(TenantContext.fromJwt(jwt)));
    }

    @GetMapping("/embed-code")
    public EmbedCode embedCode(@AuthenticationPrincipal Jwt jwt) {
        return service.embedCode(TenantContext.fromJwt(jwt));
    }

    /** Partial update: omitted or blank fields keep their value. */
    public record UpdateRequest(
            @Size(max = 80) String displayName,
            @Size(max = 500) String welcomeMessage,
            Boolean demoMode) {
    }

    public record AssistantView(UUID id, String displayName, String welcomeMessage, AssistantStatus status,
            boolean demoMode, String assistantUrl, Instant tokenRotatedAt, Instant updatedAt) {

        static AssistantView of(AssistantDetails details) {
            Assistant a = details.assistant();
            return new AssistantView(a.getId(), a.getDisplayName(), a.getWelcomeMessage(), a.getStatus(),
                    a.isDemoMode(), details.assistantUrl(), a.getTokenRotatedAt(), a.getUpdatedAt());
        }
    }
}
