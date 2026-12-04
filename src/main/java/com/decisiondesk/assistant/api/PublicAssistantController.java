package com.decisiondesk.assistant.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.assistant.application.AssistantService;
import com.decisiondesk.assistant.infrastructure.Assistant;

/** Visitor endpoints: no login; the token in the path is the only credential and decides the organization. */
@RestController
public class PublicAssistantController {

    private final AssistantService service;

    public PublicAssistantController(AssistantService service) {
        this.service = service;
    }

    /** What the chat widget shows before the first question. Unknown or revoked token: 401. */
    @GetMapping("/api/public/assistant/{token}")
    public PublicAssistantView info(@PathVariable String token) {
        Assistant assistant = service.resolve(token);
        return new PublicAssistantView(assistant.getDisplayName(), assistant.getWelcomeMessage());
    }

    public record PublicAssistantView(String displayName, String welcomeMessage) {
    }
}
