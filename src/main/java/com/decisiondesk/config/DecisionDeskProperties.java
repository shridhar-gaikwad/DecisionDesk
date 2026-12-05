package com.decisiondesk.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * Application settings under {@code decisiondesk.*} in application.yml.
 * Validated at startup, so a wrong value stops the app with a clear message instead of failing later.
 */
@Validated
@ConfigurationProperties("decisiondesk")
public record DecisionDeskProperties(
        @Valid @NotNull Ai ai,
        @Valid @NotNull Embedding embedding,
        @Valid @NotNull Rag rag,
        @Valid @NotNull Knowledge knowledge,
        @Valid @NotNull System1 system1,
        @Valid @NotNull Decision decision,
        @Valid @NotNull Security security,
        @Valid @NotNull Assistant assistant,
        @Valid @NotNull RateLimit rateLimit) {

    /** Public /api/ask limits (token buckets, refilled per minute; docs/08-security.md). */
    public record RateLimit(
            @Min(1) int askPerIpPerMinute,
            @Min(1) int askPerTokenPerMinute) {
    }

    /** Public assistant: base URL for links and embed code; key that encrypts stored tokens. */
    public record Assistant(
            @NotBlank String publicBaseUrl,
            @NotBlank(message = "is required: set ASSISTANT_TOKEN_KEY (base64 of exactly 32 random bytes)")
            String tokenEncryptionKey,
            @NotBlank String defaultWelcomeMessage) {

        @Override
        public String toString() {
            return "Assistant[publicBaseUrl=" + publicBaseUrl + ", tokenEncryptionKey=***, defaultWelcomeMessage="
                    + defaultWelcomeMessage + "]";
        }
    }

    /** Admin authentication: JWT signing and password hashing (docs/08-security.md). */
    public record Security(
            @NotBlank(message = "is required: set JWT_SECRET (base64 of at least 32 random bytes)") String jwtSecret,
            @NotBlank String jwtIssuer,
            @NotNull Duration jwtTtl,
            @Min(4) @Max(16) int bcryptStrength) {

        @Override
        public String toString() {
            return "Security[jwtSecret=***, jwtIssuer=" + jwtIssuer + ", jwtTtl=" + jwtTtl
                    + ", bcryptStrength=" + bcryptStrength + "]";
        }
    }

    /** Generation settings not covered by spring.ai.ollama.chat.*. */
    public record Ai(
            @DecimalMin("0.0") @DecimalMax("2.0") double answerTemperature) {
    }

    /** Embedding vectors; dimensions must match the vector(N) column. */
    public record Embedding(
            @Positive int dimensions,
            @NotBlank String documentPrefix,
            @NotBlank String queryPrefix) {
    }

    /** Chunking and hybrid retrieval (docs/04-knowledge-rag.md). */
    public record Rag(
            @Positive int chunkSizeTokens,
            @Min(0) int chunkOverlapTokens,
            @Positive int candidatesPerBranch,
            @Positive int rrfK,
            @Positive int topK,
            @Positive int topKMultiCondition,
            @DecimalMin("0.0") @DecimalMax("1.0") double similarityFloor) {
    }

    /** Knowledge base limits. */
    public record Knowledge(
            @Positive int maxDocumentsPerOrg,
            @Positive int maxPagesPerDocument,
            @NotNull DataSize maxFileSize,
            @NotBlank String storageDir,
            @Positive int embeddingBatchSize,
            @Min(1) @Max(8) int processingConcurrency) {
    }

    /** Decision pipeline (docs/05): LLM plan → System 1 decisions → combiner → LLM explanation. Off: RAG only. */
    public record Decision(
            boolean enabled,
            @DecimalMin("0.0") @DecimalMax("1.0") double planTemperature,
            @Min(1) @Max(6) int maxDecisions,
            @Min(1) @Max(3) int chunksPerDecision,
            @Positive int policyStateChars) {
    }

    /** The System 1 decision model (Laya) and its decision thresholds (docs/05-ai-decision-pipeline.md). */
    public record System1(
            @NotBlank String baseUrl,
            String model,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @Min(0) @Max(3) int maxRetries,
            @DecimalMin("0.5") @DecimalMax("1.0") double decidedThreshold,
            @DecimalMin("0.0") @DecimalMax("0.5") double choiceMargin) {
    }
}
