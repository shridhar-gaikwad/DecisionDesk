package com.decisiondesk.common.security;

import java.util.Base64;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * HS256 JWTs signed with a shared secret from JWT_SECRET (docs/08-security.md):
 * the encoder issues tokens at registration/login, the decoder validates every admin request.
 */
@Configuration(proxyBeanMethods = false)
public class JwtConfig {

    static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    private static final int MIN_SECRET_BYTES = 32;

    @Bean
    JwtEncoder jwtEncoder(DecisionDeskProperties properties) {
        return NimbusJwtEncoder.withSecretKey(signingKey(properties.security().jwtSecret()))
                .algorithm(ALGORITHM)
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(DecisionDeskProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(signingKey(properties.security().jwtSecret()))
                .macAlgorithm(ALGORITHM)
                .build();
        decoder.setJwtValidator(validator(properties.security().jwtIssuer()));
        return decoder;
    }

    /** Decodes the base64 secret; refuses anything shorter than 256 bits so a weak key fails at startup. */
    public static SecretKey signingKey(String base64Secret) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Secret.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "JWT_SECRET (decisiondesk.security.jwt-secret) must be base64. Generate one with: openssl rand -base64 32");
        }
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT_SECRET (decisiondesk.security.jwt-secret) must decode to at least "
                    + MIN_SECRET_BYTES + " bytes; it has " + bytes.length + ". Generate one with: openssl rand -base64 32");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    /** Signature is checked by the decoder; this adds expiry, issuer and the claims every request relies on. */
    public static OAuth2TokenValidator<Jwt> validator(String issuer) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<Object>(JwtClaimNames.SUB, JwtConfig::isUuid),
                new JwtClaimValidator<Object>(JwtTokenService.ORG_ID_CLAIM, JwtConfig::isUuid),
                new JwtClaimValidator<Object>(JwtTokenService.ROLE_CLAIM, value -> value instanceof String s && !s.isBlank()));
    }

    private static boolean isUuid(Object value) {
        if (!(value instanceof String text)) {
            return false;
        }
        try {
            UUID.fromString(text);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
