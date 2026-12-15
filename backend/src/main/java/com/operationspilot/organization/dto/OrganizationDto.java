package com.operationspilot.organization.dto;

import com.operationspilot.organization.entity.Organization;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public class OrganizationDto {
    private UUID id;
    @Size(max = 255, message = "Organization name cannot exceed 255 characters")
    private String name;
    @Size(max = 100, message = "Slug cannot exceed 100 characters")
    private String slug;
    @Pattern(regexp = "^$|^[A-Za-z]{3}$", message = "Default currency must be a 3-letter ISO code")
    private String defaultCurrency;
    @Size(max = 100, message = "Timezone cannot exceed 100 characters")
    private String timezone;
    @Size(max = 50, message = "Status cannot exceed 50 characters")
    private String status;
    private Instant createdAt;

    public OrganizationDto() {}

    public OrganizationDto(UUID id, String name, String slug, String defaultCurrency, String timezone, String status, Instant createdAt) {
        this.id = id;
        this.name = name;
        this.slug = slug;
        this.defaultCurrency = defaultCurrency;
        this.timezone = timezone;
        this.status = status;
        this.createdAt = createdAt;
    }

    public static OrganizationDto from(Organization org) {
        return new OrganizationDto(
                org.getId(),
                org.getName(),
                org.getSlug(),
                org.getDefaultCurrency(),
                org.getTimezone(),
                org.getStatus(),
                org.getCreatedAt()
        );
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public String getDefaultCurrency() { return defaultCurrency; }
    public void setDefaultCurrency(String defaultCurrency) { this.defaultCurrency = defaultCurrency; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
