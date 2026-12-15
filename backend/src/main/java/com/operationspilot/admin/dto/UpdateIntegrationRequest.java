package com.operationspilot.admin.dto;

import jakarta.validation.constraints.Size;

public class UpdateIntegrationRequest {

    @Size(max = 255, message = "Integration name cannot exceed 255 characters")
    private String name;
    @Size(max = 500, message = "Endpoint URL cannot exceed 500 characters")
    private String endpointUrl;
    @Size(max = 50, message = "Auth type cannot exceed 50 characters")
    private String authType;
    @Size(max = 500, message = "API key cannot exceed 500 characters")
    private String apiKey;
    private boolean clearApiKey;
    @Size(max = 50, message = "Status cannot exceed 50 characters")
    private String status;

    public UpdateIntegrationRequest() {}

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public void setEndpointUrl(String endpointUrl) {
        this.endpointUrl = endpointUrl;
    }

    public String getAuthType() {
        return authType;
    }

    public void setAuthType(String authType) {
        this.authType = authType;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public boolean isClearApiKey() {
        return clearApiKey;
    }

    public void setClearApiKey(boolean clearApiKey) {
        this.clearApiKey = clearApiKey;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
