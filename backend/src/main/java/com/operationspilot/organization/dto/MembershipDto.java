package com.operationspilot.organization.dto;

import com.operationspilot.identity.domain.Role;
import java.time.Instant;
import java.util.UUID;

public class MembershipDto {
    private UUID id;
    private UUID organizationId;
    private UUID userId;
    private String userEmail;
    private String userFullName;
    private Role role;
    private String status;
    private Instant createdAt;

    public MembershipDto() {}

    public MembershipDto(UUID id, UUID organizationId, UUID userId, String userEmail, String userFullName, Role role, String status, Instant createdAt) {
        this.id = id;
        this.organizationId = organizationId;
        this.userId = userId;
        this.userEmail = userEmail;
        this.userFullName = userFullName;
        this.role = role;
        this.status = status;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getUserId() { return userId; }
    public String getUserEmail() { return userEmail; }
    public String getUserFullName() { return userFullName; }
    public Role getRole() { return role; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
