package com.decisiondesk.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Issues admin access tokens. Claims (docs/07-api.md): sub = user id, org_id, role, iss, iat, exp.
 * The organization travels only inside this signed token, so a client cannot choose it.
 */
@Service
public class JwtTokenService {

    public static final String ORG_ID_CLAIM = "org_id";
    public static final String ROLE_CLAIM = "role";

    private final JwtEncoder encoder;
    private final String issuer;
    private final Duration ttl;
    private final Clock clock;

    @Autowired
    public JwtTokenService(JwtEncoder encoder, DecisionDeskProperties properties) {
        this(encoder, properties.security().jwtIssuer(), properties.security().jwtTtl(), Clock.systemUTC());
    }

    JwtTokenService(JwtEncoder encoder, String issuer, Duration ttl, Clock clock) {
        this.encoder = encoder;
        this.issuer = issuer;
        this.ttl = ttl;
        this.clock = clock;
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
        JwsHeader header = JwsHeader.with(JwtConfig.ALGORITHM).type("JWT").build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(value, ttl.toSeconds(), expiresAt);
    }

    /** A signed token and how long it is valid; never log {@code value}. */
    public record IssuedToken(String value, long expiresInSeconds, Instant expiresAt) {

        @Override
        public String toString() {
            return "IssuedToken[value=***, expiresInSeconds=" + expiresInSeconds + ", expiresAt=" + expiresAt + "]";
        }
    }
}
