package com.decisiondesk.documents.security;

import java.util.Objects;
import java.util.UUID;

/**
 * Who is calling and for which organization. Unlike the monolith, this is never built from a JWT here —
 * the gateway already validated one and forwarded X-Org-Id/X-User-Id/X-Role (see TenantHeaderFilter).
 * Internal, service-to-service endpoints (/internal/**) don't use this at all.
 */
public record TenantContext(UUID orgId, UUID userId, String role) {

    public TenantContext {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
    }
}
