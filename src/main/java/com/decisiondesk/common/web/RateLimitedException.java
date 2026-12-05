package com.decisiondesk.common.web;

/** 429 with a Retry-After header (seconds until the caller may try again). */
public class RateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public RateLimitedException(String userMessage, long retryAfterSeconds) {
        super(ErrorCode.RATE_LIMITED, userMessage);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
