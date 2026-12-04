package com.decisiondesk.assistant.infrastructure;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import com.decisiondesk.assistant.domain.AssistantStatus;

/** The organization's public assistant. Holds only the token's hash, encrypted form and prefix. */
@Entity
@Table(name = "assistant")
public class Assistant implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "welcome_message", nullable = false)
    private String welcomeMessage;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "token_ciphertext", nullable = false)
    private String tokenCiphertext;

    @Column(name = "token_prefix", nullable = false, length = 8)
    private String tokenPrefix;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AssistantStatus status;

    @Column(name = "demo_mode", nullable = false)
    private boolean demoMode;

    @Column(name = "token_rotated_at", nullable = false)
    private Instant tokenRotatedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    private boolean isNew = true;

    protected Assistant() {
        // for JPA
    }

    public Assistant(UUID id, UUID organizationId, String displayName, String welcomeMessage, StoredToken token) {
        Instant now = Instant.now();
        this.id = id;
        this.organizationId = organizationId;
        this.displayName = displayName;
        this.welcomeMessage = welcomeMessage;
        this.status = AssistantStatus.ACTIVE;
        this.createdAt = now;
        this.updatedAt = now;
        applyToken(token, now);
    }

    public void rotateToken(StoredToken token) {
        applyToken(token, Instant.now());
    }

    public void updateSettings(String displayName, String welcomeMessage, Boolean demoMode) {
        if (displayName != null) {
            this.displayName = displayName;
        }
        if (welcomeMessage != null) {
            this.welcomeMessage = welcomeMessage;
        }
        if (demoMode != null) {
            this.demoMode = demoMode;
        }
    }

    private void applyToken(StoredToken token, Instant at) {
        this.tokenHash = token.hash();
        this.tokenCiphertext = token.ciphertext();
        this.tokenPrefix = token.prefix();
        this.tokenRotatedAt = at;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getWelcomeMessage() {
        return welcomeMessage;
    }

    public String getTokenCiphertext() {
        return tokenCiphertext;
    }

    public String getTokenPrefix() {
        return tokenPrefix;
    }

    public AssistantStatus getStatus() {
        return status;
    }

    public boolean isDemoMode() {
        return demoMode;
    }

    public Instant getTokenRotatedAt() {
        return tokenRotatedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** What is persisted for a token: lookup hash, encrypted value, short prefix for logs. */
    public record StoredToken(String hash, String ciphertext, String prefix) {
    }
}
