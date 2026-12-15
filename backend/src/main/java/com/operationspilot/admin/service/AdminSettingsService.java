package com.operationspilot.admin.service;

import com.operationspilot.admin.dto.*;
import com.operationspilot.admin.entity.IntegrationConfig;
import com.operationspilot.admin.entity.OrganizationSettings;
import com.operationspilot.admin.repository.IntegrationConfigRepository;
import com.operationspilot.admin.repository.OrganizationSettingsRepository;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AdminSettingsService {

    private final OrganizationSettingsRepository settingsRepository;
    private final IntegrationConfigRepository integrationRepository;
    private final IntegrationSecretCipher secretCipher;
    private final Set<String> integrationProbeAllowedHosts;
    private TransactionTemplate transactionTemplate;

    public AdminSettingsService(
            OrganizationSettingsRepository settingsRepository,
            IntegrationConfigRepository integrationRepository,
            IntegrationSecretCipher secretCipher) {
        this(settingsRepository, integrationRepository, secretCipher, "");
    }

    @Autowired
    public AdminSettingsService(
            OrganizationSettingsRepository settingsRepository,
            IntegrationConfigRepository integrationRepository,
            IntegrationSecretCipher secretCipher,
            @Value("${operationspilot.security.integration-probe-allowed-hosts:}") String allowedHosts) {
        this.settingsRepository = settingsRepository;
        this.integrationRepository = integrationRepository;
        this.secretCipher = secretCipher;
        this.integrationProbeAllowedHosts = Arrays.stream(allowedHosts.split(","))
                .map(String::trim)
                .filter(host -> !host.isEmpty())
                .map(host -> host.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Autowired(required = false)
    public void setTransactionTemplate(TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional
    public OrganizationSettingsDto getSettings() {
        UUID orgId = TenantContext.requireCurrentTenant();
        OrganizationSettings settings = settingsRepository.findByOrganizationId(orgId)
                .orElseGet(() -> settingsRepository.save(new OrganizationSettings(orgId)));
        return OrganizationSettingsDto.from(settings);
    }

    @Transactional
    public OrganizationSettingsDto updateSettings(Map<String, Object> updates) {
        UUID orgId = TenantContext.requireCurrentTenant();
        OrganizationSettings settings = settingsRepository.findByOrganizationId(orgId)
                .orElseGet(() -> new OrganizationSettings(orgId));

        if (updates.containsKey("approvalThresholdAmount") && updates.get("approvalThresholdAmount") != null) {
            settings.setApprovalThresholdAmount(nonNegativeDecimal("approvalThresholdAmount", updates.get("approvalThresholdAmount")));
        }
        if (updates.containsKey("matchingToleranceAmount") && updates.get("matchingToleranceAmount") != null) {
            settings.setMatchingToleranceAmount(nonNegativeDecimal("matchingToleranceAmount", updates.get("matchingToleranceAmount")));
        }
        if (updates.containsKey("duplicateWindowDays") && updates.get("duplicateWindowDays") != null) {
            int days;
            try {
                days = Integer.parseInt(updates.get("duplicateWindowDays").toString());
            } catch (NumberFormatException ex) {
                throw new BusinessRuleViolationException("duplicateWindowDays must be a non-negative whole number");
            }
            if (days < 0) throw new BusinessRuleViolationException("duplicateWindowDays must be non-negative");
            settings.setDuplicateWindowDays(days);
        }
        if (updates.containsKey("autoExportApproved") && updates.get("autoExportApproved") != null) {
            Object value = updates.get("autoExportApproved");
            if (!(value instanceof Boolean) && !"true".equalsIgnoreCase(value.toString()) && !"false".equalsIgnoreCase(value.toString())) {
                throw new BusinessRuleViolationException("autoExportApproved must be true or false");
            }
            settings.setAutoExportApproved(Boolean.parseBoolean(value.toString()));
        }

        settings.setUpdatedAt(Instant.now());
        settings = settingsRepository.save(settings);
        return OrganizationSettingsDto.from(settings);
    }

    private BigDecimal nonNegativeDecimal(String name, Object value) {
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(value.toString());
        } catch (NumberFormatException ex) {
            throw new BusinessRuleViolationException(name + " must be a valid non-negative amount");
        }
        if (parsed.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessRuleViolationException(name + " must be non-negative");
        }
        return parsed;
    }

    @Transactional(readOnly = true)
    public List<IntegrationConfigDto> getIntegrations() {
        UUID orgId = TenantContext.requireCurrentTenant();
        return integrationRepository.findByOrganizationIdOrderByCreatedAtDesc(orgId)
                .stream().map(IntegrationConfigDto::from).toList();
    }

    @Transactional
    public IntegrationConfigDto createIntegration(CreateIntegrationRequest request) {
        UUID orgId = TenantContext.requireCurrentTenant();
        String maskedKey = null;
        String encryptedKey = null;
        if (request.getApiKey() != null && !request.getApiKey().isBlank()) {
            String key = request.getApiKey().trim();
            encryptedKey = secretCipher.encrypt(key);
            maskedKey = IntegrationSecretCipher.maskSecret(key);
        }

        IntegrationConfig config = new IntegrationConfig(
                orgId,
                request.getName().trim(),
                request.getIntegrationType().trim(),
                request.getEndpointUrl() != null ? request.getEndpointUrl().trim() : null,
                request.getAuthType(),
                maskedKey
        );
        config.setEncryptedApiKey(encryptedKey);
        config = integrationRepository.save(config);
        return IntegrationConfigDto.from(config);
    }

    @Transactional
    public IntegrationConfigDto updateIntegration(UUID id, UpdateIntegrationRequest request) {
        UUID orgId = TenantContext.requireCurrentTenant();
        IntegrationConfig config = integrationRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("IntegrationConfig", id));

        if (request.getName() != null && !request.getName().isBlank()) config.setName(request.getName().trim());
        if (request.getEndpointUrl() != null) config.setEndpointUrl(request.getEndpointUrl().trim());
        if (request.getAuthType() != null && !request.getAuthType().isBlank()) config.setAuthType(request.getAuthType().trim());
        if (request.getStatus() != null && !request.getStatus().isBlank()) config.setStatus(request.getStatus().trim());

        if (request.isClearApiKey()) {
            config.setEncryptedApiKey(null);
            config.setApiKeyMasked(null);
        } else if (request.getApiKey() != null && !request.getApiKey().isBlank()) {
            String key = request.getApiKey().trim();
            if (!IntegrationSecretCipher.looksMasked(key)) {
                config.setEncryptedApiKey(secretCipher.encrypt(key));
                config.setApiKeyMasked(IntegrationSecretCipher.maskSecret(key));
            }
        }

        config.setUpdatedAt(Instant.now());
        config = integrationRepository.save(config);
        return IntegrationConfigDto.from(config);
    }

    public Map<String, Object> testIntegration(UUID id) {
        UUID orgId = TenantContext.requireCurrentTenant();
        IntegrationConfig config = loadIntegrationInTx(id, orgId);
        Instant testedAt = Instant.now();

        if ("ERP_SIMULATOR".equalsIgnoreCase(config.getIntegrationType())) {
            saveTestOutcome(id, orgId, testedAt, "SIMULATED");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "SIMULATED",
                    "result", "SIMULATED",
                    "message", "Simulated connectivity check succeeded for " + config.getName(),
                    "latencyMs", 12
            );
        }

        String endpoint = config.getEndpointUrl();
        if (endpoint == null || endpoint.isBlank()) {
            saveTestOutcome(id, orgId, testedAt, "FAILED");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "FAILED",
                    "result", "FAILED",
                    "message", "Endpoint URL is not configured for " + config.getName(),
                    "latencyMs", 0
            );
        }

        URI uri;
        try {
            uri = URI.create(endpoint.trim());
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                throw new IllegalArgumentException("URL scheme must be http or https");
            }
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException("URL must have a host and cannot contain user info or a fragment");
            }
        } catch (Exception ex) {
            saveTestOutcome(id, orgId, testedAt, "FAILED");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "FAILED",
                    "result", "FAILED",
                    "message", "Invalid endpoint URL: " + ex.getMessage(),
                    "latencyMs", 0
            );
        }

        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (!integrationProbeAllowedHosts.contains(host)) {
            saveTestOutcome(id, orgId, testedAt, "BLOCKED");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "BLOCKED",
                    "result", "BLOCKED",
                    "message", "Integration probe host is not in the deployment allowlist.",
                    "latencyMs", 0
            );
        }

        String decryptedSecret = null;
        if (config.getEncryptedApiKey() != null && !config.getEncryptedApiKey().isBlank()) {
            try {
                decryptedSecret = secretCipher.decrypt(config.getEncryptedApiKey());
            } catch (Exception ex) {
                saveTestOutcome(id, orgId, testedAt, "FAILED");
                return Map.of(
                        "integrationId", config.getId(),
                        "status", "FAILED",
                        "result", "FAILED",
                        "message", "Stored integration credential could not be decrypted with the active encryption key.",
                        "latencyMs", 0
                );
            }
        }

        if (decryptedSecret != null && !decryptedSecret.isBlank()
                && !"https".equalsIgnoreCase(uri.getScheme())) {
            saveTestOutcome(id, orgId, testedAt, "FAILED");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "FAILED",
                    "result", "FAILED",
                    "message", "HTTPS is required when an integration credential is configured.",
                    "latencyMs", 0
            );
        }

        long startMs = System.currentTimeMillis();
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build()) {
            HttpRequest.Builder probeBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(3))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody());
            if (decryptedSecret != null && !decryptedSecret.isBlank()) {
                if ("BEARER".equalsIgnoreCase(config.getAuthType()) || "OAUTH2".equalsIgnoreCase(config.getAuthType())) {
                    probeBuilder.header("Authorization", "Bearer " + decryptedSecret);
                } else {
                    probeBuilder.header("X-Api-Key", decryptedSecret);
                }
            }
            HttpResponse<Void> resp = client.send(probeBuilder.build(), HttpResponse.BodyHandlers.discarding());
            long latencyMs = System.currentTimeMillis() - startMs;
            boolean ok = resp.statusCode() < 500;
            String testResult = ok ? "SUCCESS" : "HTTP_" + resp.statusCode();
            saveTestOutcome(id, orgId, testedAt, testResult);
            return Map.of(
                    "integrationId", config.getId(),
                    "status", ok ? "CONNECTED" : "DEGRADED",
                    "result", testResult,
                    "message", "Probe to " + endpoint + " returned HTTP " + resp.statusCode(),
                    "latencyMs", latencyMs
            );
        } catch (Exception ex) {
            long latencyMs = System.currentTimeMillis() - startMs;
            String errMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            saveTestOutcome(id, orgId, testedAt, "UNREACHABLE");
            return Map.of(
                    "integrationId", config.getId(),
                    "status", "UNREACHABLE",
                    "result", "FAILED",
                    "message", "Connection failed to " + endpoint + ": " + errMsg,
                    "latencyMs", latencyMs
            );
        }
    }

    private IntegrationConfig loadIntegrationInTx(UUID id, UUID orgId) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> integrationRepository.findByIdAndOrganizationId(id, orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("IntegrationConfig", id)));
        }
        return integrationRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("IntegrationConfig", id));
    }

    private void saveTestOutcome(UUID id, UUID orgId, Instant testedAt, String result) {
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> {
                IntegrationConfig refreshed = integrationRepository.findByIdAndOrganizationId(id, orgId)
                        .orElseThrow(() -> new ResourceNotFoundException("IntegrationConfig", id));
                refreshed.setLastTestedAt(testedAt);
                refreshed.setLastTestResult(result);
                integrationRepository.save(refreshed);
            });
            return;
        }
        IntegrationConfig refreshed = integrationRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("IntegrationConfig", id));
        refreshed.setLastTestedAt(testedAt);
        refreshed.setLastTestResult(result);
        integrationRepository.save(refreshed);
    }
}
