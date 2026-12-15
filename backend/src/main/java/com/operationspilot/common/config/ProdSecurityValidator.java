package com.operationspilot.common.config;

import com.operationspilot.admin.service.IntegrationSecretCipher;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@Profile("prod")
public class ProdSecurityValidator {

    private static final String DEFAULT_DEV_JWT_SECRET =
            "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";
    private static final String DEFAULT_DEV_WEBHOOK_SECRET = "whsec_test_mock_secret_key_12345";
    private static final String DEFAULT_DEV_DB_PASSWORD = "operationspilot_secret";
    private static final String DEFAULT_COMPOSE_DB_PASSWORD = "operationspilot_secure_pass_2026";
    private static final String DEFAULT_DEV_INTEGRATION_KEY = "local-dev-only-aes256-integration-secret-key-2026";

    private final String dbPassword;
    private final String jwtSecret;
    private final String webhookSecret;
    private final String integrationEncryptionKey;

    public ProdSecurityValidator(
            @Value("${spring.datasource.password:}") String dbPassword,
            @Value("${operationspilot.jwt.secret:}") String jwtSecret,
            @Value("${operationspilot.payment.webhook-secret:}") String webhookSecret,
            @Value("${operationspilot.security.integration-encryption-key:}") String integrationEncryptionKey) {
        this.dbPassword = dbPassword;
        this.jwtSecret = jwtSecret;
        this.webhookSecret = webhookSecret;
        this.integrationEncryptionKey = integrationEncryptionKey;
    }

    @PostConstruct
    public void validateProductionConfiguration() {
        if (dbPassword == null || dbPassword.isBlank()
                || DEFAULT_DEV_DB_PASSWORD.equals(dbPassword.trim())
                || DEFAULT_COMPOSE_DB_PASSWORD.equals(dbPassword.trim())
                || dbPassword.contains("CHANGE_ME")) {
            throw new IllegalStateException(
                    "Invalid production DB_PASSWORD: must be set explicitly via environment variable and not use sample/placeholder credentials."
            );
        }

        if (jwtSecret == null || jwtSecret.isBlank()
                || DEFAULT_DEV_JWT_SECRET.equals(jwtSecret.trim())
                || jwtSecret.contains("CHANGE_ME")) {
            throw new IllegalStateException(
                    "Invalid production JWT_SECRET: must be configured explicitly via environment variable (>= 32 bytes / 256 bits) and not use development defaults."
            );
        }
        String trimmedJwt = jwtSecret.trim();
        byte[] jwtKeyBytes;
        if (trimmedJwt.startsWith("base64:")) {
            try {
                jwtKeyBytes = java.util.Base64.getDecoder().decode(trimmedJwt.substring("base64:".length()).trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException(
                        "Invalid production JWT_SECRET: base64-encoded secret is malformed.", ex
                );
            }
        } else {
            jwtKeyBytes = trimmedJwt.getBytes(StandardCharsets.UTF_8);
        }
        if (jwtKeyBytes.length < 32) {
            throw new IllegalStateException(
                    "Invalid production JWT_SECRET: decoded signing key material must be at least 32 bytes / 256 bits."
            );
        }

        if (webhookSecret == null || webhookSecret.isBlank()
                || DEFAULT_DEV_WEBHOOK_SECRET.equals(webhookSecret.trim())
                || webhookSecret.contains("CHANGE_ME")) {
            throw new IllegalStateException(
                    "Invalid production PAYMENT_WEBHOOK_SECRET: must be configured explicitly via environment variable and not use development defaults."
            );
        }

        if (integrationEncryptionKey == null || integrationEncryptionKey.isBlank()
                || DEFAULT_DEV_INTEGRATION_KEY.equals(integrationEncryptionKey.trim())
                || integrationEncryptionKey.contains("CHANGE_ME")
                || !IntegrationSecretCipher.isKeyMaterialValid(integrationEncryptionKey)) {
            throw new IllegalStateException(
                    "Invalid production INTEGRATION_ENCRYPTION_KEY: must be configured explicitly (>= 32 bytes / 256-bit AES key) and not use development defaults."
            );
        }
    }
}
