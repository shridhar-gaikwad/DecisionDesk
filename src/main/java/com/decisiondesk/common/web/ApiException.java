package com.decisiondesk.common.web;

/**
 * An expected error with a stable code and a message that is safe to show to the user.
 * {@link GlobalExceptionHandler} turns it into a problem+json response.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code, String userMessage) {
        super(userMessage);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
