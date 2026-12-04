package com.decisiondesk.assistant.domain;

/** How a visitor question ended (docs/07-api.md). UNANSWERED is a normal 200 result, not an error. */
public enum AnswerOutcome {
    ANSWERED,
    UNANSWERED,
    NEEDS_REVIEW,
    ERROR
}
