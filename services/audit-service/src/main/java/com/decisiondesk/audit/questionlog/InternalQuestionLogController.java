package com.decisiondesk.audit.questionlog;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service only (not routed through the gateway, bypasses TenantHeaderFilter): Assistant
 * Service posts every answered question here. Usage logging must never block a visitor's answer,
 * so this is fire-and-forget from the caller's side (see assistant-service's QuestionLogClient) —
 * a failure here is swallowed there, not retried.
 */
@RestController
@RequestMapping("/internal/question-log")
public class InternalQuestionLogController {

    private final QuestionLogRepository repository;

    public InternalQuestionLogController(QuestionLogRepository repository) {
        this.repository = repository;
    }

    @PostMapping
    public ResponseEntity<Void> record(@Valid @RequestBody QuestionLogRequest request) {
        repository.insert(request.organizationId(), request.assistantId(), request.sessionId(), request.question(),
                request.outcome(), request.citations(), request.bestSimilarity(), request.latencyMs());
        return ResponseEntity.accepted().build();
    }
}
