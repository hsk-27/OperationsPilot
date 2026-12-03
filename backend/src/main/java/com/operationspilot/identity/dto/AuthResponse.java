package com.operationspilot.identity.dto;

import com.operationspilot.identity.domain.Role;
import com.operationspilot.organization.dto.OrganizationDto;
import java.util.UUID;

public class AuthResponse {
    private String accessToken;
    private String refreshToken;
    private String tokenType = "Bearer";
    private long expiresInMs;
    private UUID userId;
    private String email;
    private String fullName;
    private Role role;
    private UserDto user;
    private OrganizationDto organization;

    public AuthResponse() {}

    public AuthResponse(String accessToken, String refreshToken, long expiresInMs, UserDto user, OrganizationDto organization) {
        this.accessToken = accessToken;
        this.refreshToken = refreshToken;
        this.tokenType = "Bearer";
        this.expiresInMs = expiresInMs;
        this.user = user;
        this.organization = organization;
        if (user != null) {
            this.userId = user.getId();
            this.email = user.getEmail();
            this.fullName = user.getFullName();
            this.role = user.getRole();
        }
    }

    public String getAccessToken() { return accessToken; }
    public String getRefreshToken() { return refreshToken; }
    public String getTokenType() { return tokenType; }
    public long getExpiresInMs() { return expiresInMs; }
    public UUID getUserId() { return userId; }
    public String getEmail() { return email; }
    public String getFullName() { return fullName; }
    public Role getRole() { return role; }
    public UserDto getUser() { return user; }
    public OrganizationDto getOrganization() { return organization; }
}
