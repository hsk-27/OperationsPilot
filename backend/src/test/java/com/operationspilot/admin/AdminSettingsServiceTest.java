package com.operationspilot.admin;

import com.operationspilot.admin.dto.*;
import com.operationspilot.admin.entity.IntegrationConfig;
import com.operationspilot.admin.entity.OrganizationSettings;
import com.operationspilot.admin.repository.IntegrationConfigRepository;
import com.operationspilot.admin.repository.OrganizationSettingsRepository;
import com.operationspilot.admin.service.AdminSettingsService;
import com.operationspilot.admin.service.IntegrationSecretCipher;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class AdminSettingsServiceTest {

    private AdminSettingsService adminSettingsService;
    private OrganizationSettingsRepository settingsRepository;
    private IntegrationConfigRepository integrationRepository;
    private IntegrationSecretCipher secretCipher;
    private final UUID tenantId = UUID.randomUUID();
    private final Map<UUID, OrganizationSettings> settingsStore = new HashMap<>();
    private final Map<UUID, IntegrationConfig> integrationStore = new HashMap<>();

    @BeforeEach
    public void setUp() {
        TenantContext.setCurrentTenant(tenantId);
        settingsStore.clear();
        integrationStore.clear();

        settingsRepository = (OrganizationSettingsRepository) Proxy.newProxyInstance(
                OrganizationSettingsRepository.class.getClassLoader(),
                new Class<?>[]{OrganizationSettingsRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByOrganizationId".equals(name)) {
                        UUID orgId = (UUID) args[0];
                        return settingsStore.values().stream()
                                .filter(s -> orgId.equals(s.getOrganizationId()))
                                .findFirst();
                    }
                    if ("save".equals(name)) {
                        OrganizationSettings s = (OrganizationSettings) args[0];
                        if (s.getId() == null) s.setId(UUID.randomUUID());
                        settingsStore.put(s.getId(), s);
                        return s;
                    }
                    return null;
                }
        );

        integrationRepository = (IntegrationConfigRepository) Proxy.newProxyInstance(
                IntegrationConfigRepository.class.getClassLoader(),
                new Class<?>[]{IntegrationConfigRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByOrganizationIdOrderByCreatedAtDesc".equals(name)) {
                        UUID orgId = (UUID) args[0];
                        return integrationStore.values().stream()
                                .filter(i -> orgId.equals(i.getOrganizationId()))
                                .sorted(Comparator.comparing(IntegrationConfig::getCreatedAt).reversed())
                                .toList();
                    }
                    if ("findByIdAndOrganizationId".equals(name)) {
                        UUID id = (UUID) args[0];
                        UUID orgId = (UUID) args[1];
                        IntegrationConfig c = integrationStore.get(id);
                        if (c != null && orgId.equals(c.getOrganizationId())) {
                            return Optional.of(c);
                        }
                        return Optional.empty();
                    }
                    if ("save".equals(name)) {
                        IntegrationConfig c = (IntegrationConfig) args[0];
                        if (c.getId() == null) c.setId(UUID.randomUUID());
                        integrationStore.put(c.getId(), c);
                        return c;
                    }
                    return null;
                }
        );

        secretCipher = new IntegrationSecretCipher("test-only-integration-aes256-gcm-key-2026");
        adminSettingsService = new AdminSettingsService(settingsRepository, integrationRepository, secretCipher);
    }

    @AfterEach
    public void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Retrieve and update organization operational settings")
    public void testGetAndUpdateSettings() {
        OrganizationSettingsDto initial = adminSettingsService.getSettings();
        assertNotNull(initial);
        assertEquals(tenantId, initial.getOrganizationId());
        assertEquals(new BigDecimal("5000.00"), initial.getApprovalThresholdAmount());
        assertEquals(new BigDecimal("1.00"), initial.getMatchingToleranceAmount());

        Map<String, Object> updates = Map.of(
                "approvalThresholdAmount", "10000.00",
                "matchingToleranceAmount", "5.00",
                "autoExportApproved", "true"
        );
        OrganizationSettingsDto updated = adminSettingsService.updateSettings(updates);
        assertEquals(new BigDecimal("10000.00"), updated.getApprovalThresholdAmount());
        assertEquals(new BigDecimal("5.00"), updated.getMatchingToleranceAmount());
        assertTrue(updated.isAutoExportApproved());
    }

    @Test
    @DisplayName("Reject negative operational policy values")
    public void rejectsNegativePolicyValues() {
        assertThrows(BusinessRuleViolationException.class,
                () -> adminSettingsService.updateSettings(Map.of("approvalThresholdAmount", "-1.00")));
        assertThrows(BusinessRuleViolationException.class,
                () -> adminSettingsService.updateSettings(Map.of("matchingToleranceAmount", "-0.01")));
        assertThrows(BusinessRuleViolationException.class,
                () -> adminSettingsService.updateSettings(Map.of("duplicateWindowDays", -1)));
        assertThrows(BusinessRuleViolationException.class,
                () -> adminSettingsService.updateSettings(Map.of("autoExportApproved", "yes")));
    }

    @Test
    @DisplayName("Create integration with masked API key, update, and test connectivity")
    public void testIntegrationLifecycle() {
        CreateIntegrationRequest simReq = new CreateIntegrationRequest();
        simReq.setName("Local ERP Simulator");
        simReq.setIntegrationType("ERP_SIMULATOR");
        IntegrationConfigDto simCreated = adminSettingsService.createIntegration(simReq);
        Map<String, Object> simTest = adminSettingsService.testIntegration(simCreated.getId());
        assertEquals("SIMULATED", simTest.get("status"));
        assertEquals("SIMULATED", simTest.get("result"));

        CreateIntegrationRequest createReq = new CreateIntegrationRequest();
        createReq.setName("NetSuite ERP Production");
        createReq.setIntegrationType("ERP_NETSUITE");
        createReq.setEndpointUrl("http://127.0.0.1:1/unreachable-erp");
        createReq.setApiKey("secret-token-abcdef12345");

        IntegrationConfigDto created = adminSettingsService.createIntegration(createReq);
        assertNotNull(created.getId());
        assertEquals("NetSuite ERP Production", created.getName());
        assertEquals("...2345", created.getApiKeyMasked());
        assertTrue(created.isHasApiKey());
        assertEquals("ACTIVE", created.getStatus());

        IntegrationConfig storedAfterCreate = integrationStore.get(created.getId());
        assertNotNull(storedAfterCreate.getEncryptedApiKey());
        assertTrue(storedAfterCreate.getEncryptedApiKey().startsWith("enc:v1:"));
        assertFalse(storedAfterCreate.getEncryptedApiKey().contains("secret-token-abcdef12345"));

        Map<String, Object> blockedProbe = adminSettingsService.testIntegration(created.getId());
        assertEquals("BLOCKED", blockedProbe.get("status"));
        assertTrue(blockedProbe.get("message").toString().contains("deployment allowlist"));

        AdminSettingsService allowlistedService = new AdminSettingsService(
                settingsRepository, integrationRepository, secretCipher, "127.0.0.1");
        Map<String, Object> insecureProbe = allowlistedService.testIntegration(created.getId());
        assertEquals("FAILED", insecureProbe.get("status"));
        assertTrue(insecureProbe.get("message").toString().contains("HTTPS is required"));

        // Preserving credential when omitted or masked on PATCH
        UpdateIntegrationRequest omitKeyUpdate = new UpdateIntegrationRequest();
        omitKeyUpdate.setName("NetSuite ERP Updated");
        omitKeyUpdate.setApiKey("...2345");
        IntegrationConfigDto updatedPreserved = adminSettingsService.updateIntegration(created.getId(), omitKeyUpdate);
        assertEquals("NetSuite ERP Updated", updatedPreserved.getName());
        assertTrue(updatedPreserved.isHasApiKey());
        assertEquals("...2345", updatedPreserved.getApiKeyMasked());
        assertEquals(storedAfterCreate.getEncryptedApiKey(), integrationStore.get(created.getId()).getEncryptedApiKey());

        // Replacing credential writes new ciphertext + mask
        UpdateIntegrationRequest rotateKeyUpdate = new UpdateIntegrationRequest();
        rotateKeyUpdate.setApiKey("rotated-token-xyz9876");
        IntegrationConfigDto updatedRotated = adminSettingsService.updateIntegration(created.getId(), rotateKeyUpdate);
        assertTrue(updatedRotated.isHasApiKey());
        assertEquals("...9876", updatedRotated.getApiKeyMasked());

        // Clearing credential wipes encrypted ciphertext and masked preview
        UpdateIntegrationRequest clearKeyUpdate = new UpdateIntegrationRequest();
        clearKeyUpdate.setClearApiKey(true);
        IntegrationConfigDto updatedCleared = adminSettingsService.updateIntegration(created.getId(), clearKeyUpdate);
        assertFalse(updatedCleared.isHasApiKey());
        assertNull(updatedCleared.getApiKeyMasked());
        assertNull(integrationStore.get(created.getId()).getEncryptedApiKey());

        List<IntegrationConfigDto> list = adminSettingsService.getIntegrations();
        assertEquals(2, list.size());

        Map<String, Object> testResult = allowlistedService.testIntegration(created.getId());
        assertEquals("UNREACHABLE", testResult.get("status"));
        assertEquals("FAILED", testResult.get("result"));
    }
}
