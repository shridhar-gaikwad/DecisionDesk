package com.decisiondesk.audit.security;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is calling and for which organization. Never built from a JWT here — the gateway already
 * validated one and forwarded X-Org-Id/X-User-Id/X-Role (see TenantHeaderFilter). The
 * service-to-service /internal/** endpoint doesn't use this at all.
 */
public record TenantContext(UUID orgId, UUID userId, String role) {

    public TenantContext {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
    }
}
