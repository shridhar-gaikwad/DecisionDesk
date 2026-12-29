package com.decisiondesk.documents.config;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/** Settings under {@code documents.*} in application.yml. */
@Validated
@ConfigurationProperties("documents")
public record DocumentsProperties(
        @NotBlank(message = "is required: set JWT_SECRET (base64 of at least 32 random bytes)") String jwtSecret,
        @NotBlank String jwtIssuer,
        Duration jwtTtl,
        @Min(4) @Max(16) int bcryptStrength,
        @Positive int maxDocumentsPerOrg,
        @Positive int maxPagesPerDocument,
        DataSize maxFileSize,
        @NotBlank String storageDir,
        @NotBlank String ingestionServiceUrl,
        @NotBlank String assistantPublicBaseUrl,
        @NotBlank(message = "is required: set ASSISTANT_TOKEN_KEY (base64 of exactly 32 random bytes)")
        String assistantTokenKey,
        @NotBlank String assistantDefaultWelcomeMessage) {

    @Override
    public String toString() {
        return "DocumentsProperties[jwtSecret=***, assistantTokenKey=***, storageDir=" + storageDir
                + ", maxDocumentsPerOrg=" + maxDocumentsPerOrg + ", maxPagesPerDocument=" + maxPagesPerDocument + "]";
    }
}
