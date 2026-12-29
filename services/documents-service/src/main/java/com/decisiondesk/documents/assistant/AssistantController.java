package com.decisiondesk.documents.assistant;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.documents.assistant.AssistantService.AssistantDetails;
import com.decisiondesk.documents.assistant.AssistantService.EmbedCode;
import com.decisiondesk.documents.security.CurrentTenant;

/** Admin view of the organization's assistant — tenant resolved from the gateway-forwarded headers. */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    private final AssistantService service;
    private final CurrentTenant currentTenant;

    public AssistantController(AssistantService service, CurrentTenant currentTenant) {
        this.service = service;
        this.currentTenant = currentTenant;
    }

    @GetMapping
    public AssistantView get() {
        return AssistantView.of(service.current(currentTenant.get()));
    }

    @PatchMapping
    public AssistantView update(@Valid @RequestBody UpdateRequest request) {
        return AssistantView.of(service.update(currentTenant.get(), request.displayName(),
                request.welcomeMessage(), request.demoMode()));
    }

    @PostMapping("/regenerate-token")
    public AssistantView regenerateToken() {
        return AssistantView.of(service.regenerateToken(currentTenant.get()));
    }

    @GetMapping("/embed-code")
    public EmbedCode embedCode() {
        return service.embedCode(currentTenant.get());
    }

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
