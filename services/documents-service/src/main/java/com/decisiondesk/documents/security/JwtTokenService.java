package com.decisiondesk.documents.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.decisiondesk.documents.config.DocumentsProperties;

/** Issues admin access tokens: sub = user id, org_id, role, iss, iat, exp — same claims the gateway expects. */
@Service
public class JwtTokenService {

    public static final String ORG_ID_CLAIM = "org_id";
    public static final String ROLE_CLAIM = "role";

    private final JwtEncoder encoder;
    private final String issuer;
    private final Duration ttl;
    private final Clock clock = Clock.systemUTC();

    public JwtTokenService(JwtEncoder encoder, DocumentsProperties properties) {
        this.encoder = encoder;
        this.issuer = properties.jwtIssuer();
        this.ttl = properties.jwtTtl() != null ? properties.jwtTtl() : Duration.ofHours(1);
    }

    public IssuedToken issue(UUID userId, UUID orgId, String role) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(ORG_ID_CLAIM, orgId.toString())
                .claim(ROLE_CLAIM, role)
                .build();
        JwsHeader header = JwsHeader.with(JwtEncoderConfig.ALGORITHM).type("JWT").build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(value, ttl.toSeconds(), expiresAt);
    }

    public record IssuedToken(String value, long expiresInSeconds, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedToken[value=***, expiresInSeconds=" + expiresInSeconds + ", expiresAt=" + expiresAt + "]";
        }
    }
}
