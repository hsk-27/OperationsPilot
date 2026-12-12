package com.operationspilot.identity.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_token_sessions")
public class RefreshTokenSession {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "token_hash", nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean revoked = false;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public RefreshTokenSession() {}

    public RefreshTokenSession(UUID userId, String tokenHash, Instant expiresAt) {
        this(userId, null, tokenHash, expiresAt);
    }

    public RefreshTokenSession(UUID userId, UUID organizationId, String tokenHash, Instant expiresAt) {
        this.userId = userId;
        this.organizationId = organizationId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.revoked = false;
        this.createdAt = Instant.now();
    }

    public boolean isActive() {
        return !revoked && revokedAt == null && expiresAt.isAfter(Instant.now());
    }

    public void revoke() {
        this.revoked = true;
        this.revokedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getUserId() { return userId; }
    public UUID getOrganizationId() { return organizationId; }
    public String getTokenHash() { return tokenHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isRevoked() { return revoked || revokedAt != null; }
    public boolean isExpired() { return expiresAt.isBefore(Instant.now()); }
    public Instant getRevokedAt() { return revokedAt; }
    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
        if (revokedAt != null) {
            this.revoked = true;
        }
    }
    public Instant getCreatedAt() { return createdAt; }
}
