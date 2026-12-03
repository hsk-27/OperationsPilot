package com.operationspilot.identity.dto;

import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import java.time.Instant;
import java.util.UUID;

public class UserDto {
    private UUID id;
    private String email;
    private String firstName;
    private String lastName;
    private String fullName;
    private Role role;
    private UUID organizationId;
    private String status;
    private Instant createdAt;

    public UserDto() {}

    public UserDto(UUID id, String email, String firstName, String lastName, String fullName, Role role, UUID organizationId, String status, Instant createdAt) {
        this.id = id;
        this.email = email;
        this.firstName = firstName;
        this.lastName = lastName;
        this.fullName = fullName;
        this.role = role;
        this.organizationId = organizationId;
        this.status = status;
        this.createdAt = createdAt;
    }

    public static UserDto from(User user, Role role, UUID organizationId) {
        return new UserDto(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.getFullName(),
                role != null ? role : user.getRole(),
                organizationId,
                user.getStatus(),
                user.getCreatedAt()
        );
    }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getFullName() { return fullName; }
    public Role getRole() { return role; }
    public UUID getOrganizationId() { return organizationId; }
    public String getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
}
