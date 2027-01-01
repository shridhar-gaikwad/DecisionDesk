package com.decisiondesk.audit.questionlog;

/** How a visitor question ended, ported from the monolith's assistant.domain.AnswerOutcome.
 * UNANSWERED is a normal outcome, not an error. */
public enum AnswerOutcome {
    ANSWERED,
    UNANSWERED,
    NEEDS_REVIEW,
    ERROR
}
