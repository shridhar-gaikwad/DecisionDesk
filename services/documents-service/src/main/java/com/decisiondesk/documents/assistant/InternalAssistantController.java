package com.decisiondesk.documents.assistant;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service only: Assistant Service resolves a visitor's token here (never reads the assistant
 * table directly) since this service owns the token's crypto. Not routed through the gateway.
 */
@RestController
@RequestMapping("/internal/assistants")
public class InternalAssistantController {

    private final AssistantService service;

    public InternalAssistantController(AssistantService service) {
        this.service = service;
    }

    @GetMapping("/by-token/{token}")
    public ResolvedAssistant resolve(@PathVariable String token) {
        Assistant assistant = service.resolve(token);
        return new ResolvedAssistant(assistant.getId(), assistant.getOrganizationId(), assistant.getDisplayName(),
                assistant.getWelcomeMessage(), assistant.isDemoMode(), assistant.getStatus());
    }

    public record ResolvedAssistant(UUID assistantId, UUID organizationId, String displayName,
            String welcomeMessage, boolean demoMode, AssistantStatus status) {
    }
}
