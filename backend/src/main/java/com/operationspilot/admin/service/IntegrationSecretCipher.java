package com.operationspilot.admin.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Authenticating AES-256-GCM cipher for external integration API secrets stored at rest.
 * Format: {@code enc:v1:<base64-iv>:<base64-ciphertext-and-tag>}.
 */
@Component
public class IntegrationSecretCipher {

    private static final String PREFIX = "enc:v1:";
    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final int MIN_KEY_MATERIAL_CHARS = 32;

    private final SecureRandom secureRandom = new SecureRandom();
    private final SecretKey secretKey;

    public IntegrationSecretCipher(
            @Value("${operationspilot.security.integration-encryption-key:}") String configuredKey) {
        this.secretKey = deriveKeyIfValid(configuredKey);
    }

    public boolean isConfigured() {
        return secretKey != null;
    }

    public static boolean isKeyMaterialValid(String configuredKey) {
        return deriveKeyIfValid(configuredKey) != null;
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        SecretKey key = requireSecretKey();
        byte[] iv = new byte[GCM_IV_LENGTH_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return PREFIX
                    + Base64.getEncoder().encodeToString(iv)
                    + ":"
                    + Base64.getEncoder().encodeToString(encrypted);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt integration credential", ex);
        }
    }

    public String decrypt(String encryptedValue) {
        if (encryptedValue == null || encryptedValue.isBlank()) {
            return null;
        }
        if (!encryptedValue.startsWith(PREFIX)) {
            throw new IllegalStateException("Encrypted integration secret has unsupported format");
        }
        SecretKey key = requireSecretKey();
        String payload = encryptedValue.substring(PREFIX.length());
        String[] parts = payload.split(":", 2);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalStateException("Encrypted integration secret is malformed");
        }
        try {
            byte[] iv = Base64.getDecoder().decode(parts[0]);
            byte[] cipherBytes = Base64.getDecoder().decode(parts[1]);
            if (iv.length != GCM_IV_LENGTH_BYTES) {
                throw new IllegalStateException("Encrypted integration secret has invalid nonce length");
            }
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] plainBytes = cipher.doFinal(cipherBytes);
            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Failed to decrypt integration credential (invalid key or tampered ciphertext)", ex);
        }
    }

    public static String maskSecret(String rawSecret) {
        if (rawSecret == null || rawSecret.isBlank()) {
            return null;
        }
        String trimmed = rawSecret.trim();
        return trimmed.length() > 4 ? "..." + trimmed.substring(trimmed.length() - 4) : "****";
    }

    public static boolean looksMasked(String candidate) {
        if (candidate == null) {
            return false;
        }
        String trimmed = candidate.trim();
        return "****".equals(trimmed) || (trimmed.startsWith("...") && trimmed.length() <= 8);
    }

    private SecretKey requireSecretKey() {
        if (secretKey == null) {
            throw new IllegalStateException(
                    "Integration encryption key is not configured or is weaker than 256 bits. Set INTEGRATION_ENCRYPTION_KEY.");
        }
        return secretKey;
    }

    private static SecretKey deriveKeyIfValid(String configuredKey) {
        if (configuredKey == null) {
            return null;
        }
        String trimmed = configuredKey.trim();
        if (trimmed.isBlank() || trimmed.contains("CHANGE_ME")) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(trimmed);
            if (decoded.length == 32) {
                return new SecretKeySpec(decoded, "AES");
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to raw UTF-8 length check below.
        }
        byte[] rawBytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (rawBytes.length < MIN_KEY_MATERIAL_CHARS) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawBytes);
            return new SecretKeySpec(Arrays.copyOf(digest, 32), "AES");
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 unavailable for integration key derivation", ex);
        }
    }
}
