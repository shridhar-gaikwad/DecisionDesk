package com.decisiondesk.documents.security;

import java.util.Base64;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.decisiondesk.documents.config.DocumentsProperties;

/**
 * Issues the same HS256 JWTs the monolith did. documents.jwt-secret (JWT_SECRET) must be the exact value the
 * API Gateway decodes with — there is no shared library between services, so keep both envs in sync by hand.
 */
@Configuration(proxyBeanMethods = false)
public class JwtEncoderConfig {

    public static final MacAlgorithm ALGORITHM = MacAlgorithm.HS256;
    private static final int MIN_SECRET_BYTES = 32;

    @Bean
    JwtEncoder jwtEncoder(DocumentsProperties properties) {
        return NimbusJwtEncoder.withSecretKey(signingKey(properties.jwtSecret())).algorithm(ALGORITHM).build();
    }

    static SecretKey signingKey(String base64Secret) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Secret.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "documents.jwt-secret (JWT_SECRET) must be base64. Generate one with: openssl rand -base64 32");
        }
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "documents.jwt-secret (JWT_SECRET) must decode to at least " + MIN_SECRET_BYTES + " bytes.");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
