package com.decisiondesk.gateway;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Gateway settings under {@code gateway.*}. The JWT secret/issuer must match Documents Service's
 * decisiondesk.security.jwt-secret / jwt-issuer exactly — the gateway only decodes, never issues, tokens.
 */
@Validated
@ConfigurationProperties("gateway")
public record GatewayProperties(
        @NotBlank(message = "is required: set JWT_SECRET, the same value Documents Service signs with") String jwtSecret,
        @NotBlank String jwtIssuer,
        @NotBlank String documentsServiceUrl,
        @NotBlank String assistantServiceUrl,
        @NotBlank String auditServiceUrl) {

    @Override
    public String toString() {
        return "GatewayProperties[jwtSecret=***, jwtIssuer=" + jwtIssuer
                + ", documentsServiceUrl=" + documentsServiceUrl
                + ", assistantServiceUrl=" + assistantServiceUrl
                + ", auditServiceUrl=" + auditServiceUrl + "]";
    }
}
