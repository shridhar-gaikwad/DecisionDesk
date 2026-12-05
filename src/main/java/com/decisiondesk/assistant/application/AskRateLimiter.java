package com.decisiondesk.assistant.application;

import org.springframework.stereotype.Component;

import com.decisiondesk.common.web.RateLimitedException;
import com.decisiondesk.common.web.RateLimiter;
import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Limits POST /api/ask (docs/08-security.md): per visitor IP, so one visitor cannot flood an assistant, and per
 * assistant token, so a leaked embed cannot drain the organization's model capacity. Checked before any database
 * or model work. Tokens are keyed by their SHA-256, never stored in plain text.
 */
@Component
public class AskRateLimiter {

    private final RateLimiter perIp;
    private final RateLimiter perToken;

    public AskRateLimiter(DecisionDeskProperties properties) {
        this.perIp = new RateLimiter(properties.rateLimit().askPerIpPerMinute());
        this.perToken = new RateLimiter(properties.rateLimit().askPerTokenPerMinute());
    }

    public void check(String clientIp, String token) {
        long wait = perIp.tryAcquire(clientIp == null ? "unknown" : clientIp);
        if (wait > 0) {
            throw new RateLimitedException(
                    "You're asking questions too quickly. Please wait " + wait + " seconds and try again.", wait);
        }
        wait = perToken.tryAcquire(AssistantTokens.hash(token == null ? "" : token));
        if (wait > 0) {
            throw new RateLimitedException(
                    "This assistant is receiving too many questions right now. Please try again in " + wait
                            + " seconds.", wait);
        }
    }
}
