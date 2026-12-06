package com.operationspilot.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.admin.dto.CreateIntegrationRequest;
import com.operationspilot.admin.dto.UpdateIntegrationRequest;
import com.operationspilot.admin.entity.IntegrationConfig;
import com.operationspilot.admin.repository.IntegrationConfigRepository;
import com.operationspilot.identity.dto.LoginRequest;
import com.operationspilot.identity.dto.RegisterRequest;
import com.operationspilot.identity.dto.UpdateUserStatusRequest;
import com.operationspilot.identity.security.RateLimitingFilter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityHardeningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IntegrationConfigRepository integrationRepository;

    @Autowired
    private RateLimitingFilter rateLimitingFilter;

    @BeforeEach
    void resetLimiterBefore() {
        rateLimitingFilter.clearBuckets();
    }

    @AfterEach
    void resetLimiterAfter() {
        rateLimitingFilter.clearBuckets();
    }

    @Test
    @DisplayName("Refresh cookie attributes, CSRF header/origin checks, rotation, and replay detection work end-to-end")
    void enforcesCookieCsrfAndRotationLifecycle() throws Exception {
        LoginRequest login = new LoginRequest("admin@opspilot.io", "Password123!");
        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andReturn();

        String setCookieHeader = loginRes.getResponse().getHeader("Set-Cookie");
        assertThat(setCookieHeader).isNotNull();
        assertThat(setCookieHeader).contains("HttpOnly");
        assertThat(setCookieHeader).contains("SameSite=Strict");

        Cookie refreshCookie = loginRes.getResponse().getCookie("operationspilot_refresh");
        assertThat(refreshCookie).isNotNull();
        assertThat(refreshCookie.isHttpOnly()).isTrue();

        // 1. Cookie refresh without X-Requested-With header is blocked as CSRF
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.properties.code").value("CSRF_HEADER_REQUIRED"));

        // 2a. Cookie refresh from untrusted cross-site Origin is rejected
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Origin", "https://evil-attacker.example"))
                .andExpect(status().isForbidden());

        // 2b. Cookie refresh with untrusted Referer (when Origin omitted) is rejected by controller CSRF check
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Referer", "https://evil-attacker.example/exploit.html"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.properties.code").value("CSRF_REFERER_REJECTED"));

        // 3. Trusted origin + X-Requested-With rotates cookie and issues new access token
        MvcResult refreshRes = mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andReturn();

        Cookie rotatedCookie = refreshRes.getResponse().getCookie("operationspilot_refresh");
        assertThat(rotatedCookie).isNotNull();
        assertThat(rotatedCookie.getValue()).isNotEqualTo(refreshCookie.getValue());

        // 4. Replaying old rotated refresh cookie triggers reuse detection & revokes session family
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(refreshCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(rotatedCookie)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Deactivating a user immediately revokes refresh sessions and blocks Bearer & refresh access")
    void deactivatingUserRevokesSessionsAndBlocksAccess() throws Exception {
        String email = "suspend-" + UUID.randomUUID() + "@opspilot.io";
        RegisterRequest regReq = new RegisterRequest(email, "Password123!", "Temp", "Operator", "Temp Org " + UUID.randomUUID());

        MvcResult regRes = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(regReq)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regRes.getResponse().getContentAsString()).path("data");
        String userToken = regJson.path("accessToken").asText();
        String targetUserId = regJson.path("user").path("id").asText();
        Cookie userRefreshCookie = regRes.getResponse().getCookie("operationspilot_refresh");
        assertThat(userRefreshCookie).isNotNull();

        // Admin disables the newly created user
        MvcResult adminLogin = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("admin@stockflow.com", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = objectMapper.readTree(adminLogin.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();

        mockMvc.perform(patch("/api/v1/admin/users/" + targetUserId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateUserStatusRequest(false))))
                .andExpect(status().isOk());

        // Existing Bearer JWT is rejected because UserPrincipal.isEnabled() is false
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isUnauthorized());

        // Existing refresh cookie was revoked on deactivation
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .cookie(userRefreshCookie)
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Integration credentials are AES-GCM encrypted in DB, masked in API responses, preserved/cleared cleanly, and probes are rate-limited")
    void encryptsIntegrationSecretsAndRateLimitsProbes() throws Exception {
        MvcResult loginRes = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("admin@opspilot.io", "Password123!"))))
                .andExpect(status().isOk())
                .andReturn();

        String ownerToken = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();

        CreateIntegrationRequest createReq = new CreateIntegrationRequest();
        createReq.setName("Security Test ERP Simulator");
        createReq.setIntegrationType("ERP_SIMULATOR");
        createReq.setEndpointUrl("https://erp.example.com/hook");
        createReq.setApiKey("sk_live_very_secret_erp_key_9988");

        MvcResult createRes = mockMvc.perform(post("/api/v1/integrations")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.apiKeyMasked").value("...9988"))
                .andExpect(jsonPath("$.data.hasApiKey").value(true))
                .andReturn();

        String responseBody = createRes.getResponse().getContentAsString();
        assertThat(responseBody).doesNotContain("sk_live_very_secret_erp_key_9988");
        assertThat(responseBody).doesNotContain("enc:v1:");

        UUID integrationId = UUID.fromString(objectMapper.readTree(responseBody).path("data").path("id").asText());
        IntegrationConfig persisted = integrationRepository.findById(integrationId).orElseThrow();
        assertThat(persisted.getEncryptedApiKey()).startsWith("enc:v1:");
        assertThat(persisted.getEncryptedApiKey()).doesNotContain("sk_live_very_secret_erp_key_9988");
        String firstCiphertext = persisted.getEncryptedApiKey();

        // Update name without passing apiKey -> preserves existing encrypted secret
        UpdateIntegrationRequest keepReq = new UpdateIntegrationRequest();
        keepReq.setName("Security Test ERP Renamed");
        mockMvc.perform(patch("/api/v1/integrations/" + integrationId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(keepReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasApiKey").value(true))
                .andExpect(jsonPath("$.data.apiKeyMasked").value("...9988"));

        assertThat(integrationRepository.findById(integrationId).orElseThrow().getEncryptedApiKey())
                .isEqualTo(firstCiphertext);

        // Clear credential via clearApiKey=true
        UpdateIntegrationRequest clearReq = new UpdateIntegrationRequest();
        clearReq.setClearApiKey(true);
        mockMvc.perform(patch("/api/v1/integrations/" + integrationId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(clearReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasApiKey").value(false));

        IntegrationConfig cleared = integrationRepository.findById(integrationId).orElseThrow();
        assertThat(cleared.getEncryptedApiKey()).isNull();
        assertThat(cleared.getApiKeyMasked()).isNull();

        // Verify integration connectivity test route rate limit (default 20 req/min)
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(post("/api/v1/integrations/" + integrationId + "/test")
                            .header("Authorization", "Bearer " + ownerToken))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/v1/integrations/" + integrationId + "/test")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isTooManyRequests());
    }
}
