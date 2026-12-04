package com.decisiondesk.assistant.api;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.assistant.application.AskService;
import com.decisiondesk.assistant.application.AskService.AskResult;
import com.decisiondesk.assistant.domain.AnswerOutcome;
import com.decisiondesk.assistant.infrastructure.QuestionLogRepository.Citation;

/** Visitor question endpoint (no login). The assistant token in the body is the only credential. */
@RestController
public class AskController {

    private final AskService service;

    public AskController(AskService service) {
        this.service = service;
    }

    @PostMapping("/api/ask")
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        AskResult result = service.ask(request.assistantToken(), request.question(), request.sessionId());
        return new AskResponse(result.answer(), result.outcome(), result.references());
    }

    /**
     * question length is checked in the service so visitors get QUESTION_EMPTY / QUESTION_TOO_LONG.
     * includeTrace is a Boolean (not boolean): the widget omits it, and a missing primitive would make
     * Jackson fail the whole request instead of defaulting (FR-22, not yet wired up).
     */
    public record AskRequest(
            String assistantToken,
            @Size(max = 5000) String question,
            @Size(max = 64) String sessionId,
            Boolean includeTrace) {
    }

    public record AskResponse(String answer, AnswerOutcome outcome, List<Citation> references) {
    }
}
