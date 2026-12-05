package com.decisiondesk.assistant.api;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.decisiondesk.assistant.application.AskRateLimiter;
import com.decisiondesk.assistant.application.AskService;
import com.decisiondesk.assistant.application.AskService.AskResult;
import com.decisiondesk.assistant.domain.AnswerOutcome;
import com.decisiondesk.assistant.infrastructure.QuestionLogRepository.Citation;
import com.decisiondesk.decision.DecisionTrace;

/** Visitor question endpoint (no login). The assistant token in the body is the only credential. */
@RestController
public class AskController {

    private final AskService service;
    private final AskRateLimiter rateLimiter;

    public AskController(AskService service, AskRateLimiter rateLimiter) {
        this.service = service;
        this.rateLimiter = rateLimiter;
    }

    /** Rate-limited per client IP and per token before any lookup or model call (429 + Retry-After). */
    @PostMapping("/api/ask")
    public AskResponse ask(@Valid @RequestBody AskRequest request, HttpServletRequest http) {
        rateLimiter.check(http.getRemoteAddr(), request.assistantToken());
        AskResult result = service.ask(request.assistantToken(), request.question(), request.sessionId());
        return new AskResponse(result.answer(), result.outcome(), result.references(),
                Boolean.TRUE.equals(request.includeTrace()) ? result.trace() : null);
    }

    /**
     * question length is checked in the service so visitors get QUESTION_EMPTY / QUESTION_TOO_LONG.
     * includeTrace is a Boolean (not boolean): the widget omits it, and a missing primitive would make
     * Jackson fail the whole request instead of defaulting (FR-22).
     */
    public record AskRequest(
            String assistantToken,
            @Size(max = 5000) String question,
            @Size(max = 64) String sessionId,
            Boolean includeTrace) {
    }

    /** trace is left out of the JSON unless the request set includeTrace. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AskResponse(String answer, AnswerOutcome outcome, List<Citation> references,
            DecisionTrace trace) {
    }
}
