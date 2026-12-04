package com.decisiondesk.common.security;

import java.util.Objects;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Who is calling and for which organization. Built only from a server-validated credential
 * (a signed JWT here; an assistant token later) and passed explicitly down to repositories
 * (docs/03-multi-tenancy.md). Never built from request bodies, paths or query strings.
 */
public record TenantContext(UUID orgId, UUID principalId, PrincipalType principalType) {

    public enum PrincipalType { ADMIN, ASSISTANT }

    public TenantContext {
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(principalType, "principalType");
    }

    /** From an admin JWT that the resource server has already verified (signature, issuer, expiry, claims). */
    public static TenantContext fromJwt(Jwt jwt) {
        return new TenantContext(
                UUID.fromString(jwt.getClaimAsString(JwtTokenService.ORG_ID_CLAIM)),
                UUID.fromString(jwt.getSubject()),
                PrincipalType.ADMIN);
    }
}
