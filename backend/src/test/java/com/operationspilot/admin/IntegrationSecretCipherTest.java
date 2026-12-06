package com.operationspilot.admin;

import com.operationspilot.admin.service.IntegrationSecretCipher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IntegrationSecretCipherTest {

    @Test
    @DisplayName("AES-256-GCM uses unique random IV per encryption and restores exact plaintext")
    void encryptsWithUniqueIvAndDecryptsCleanly() {
        byte[] rawKey = new byte[32];
        new SecureRandom().nextBytes(rawKey);
        String b64Key = Base64.getEncoder().encodeToString(rawKey);

        IntegrationSecretCipher cipher = new IntegrationSecretCipher(b64Key);
        assertThat(cipher.isConfigured()).isTrue();

        String c1 = cipher.encrypt("super-secret-erp-token-001");
        String c2 = cipher.encrypt("super-secret-erp-token-001");

        assertThat(c1).startsWith("enc:v1:");
        assertThat(c2).startsWith("enc:v1:");
        assertThat(c1).isNotEqualTo(c2);
        assertThat(c1).doesNotContain("super-secret-erp-token-001");

        assertThat(cipher.decrypt(c1)).isEqualTo("super-secret-erp-token-001");
        assertThat(cipher.decrypt(c2)).isEqualTo("super-secret-erp-token-001");
    }

    @Test
    @DisplayName("Decrypt rejects wrong encryption key or tampered GCM ciphertext")
    void rejectsTamperedCiphertextOrWrongKey() {
        IntegrationSecretCipher primary = new IntegrationSecretCipher("key-one-minimum-thirty-two-bytes-long-001");
        IntegrationSecretCipher wrongKey = new IntegrationSecretCipher("key-two-minimum-thirty-two-bytes-long-002");

        String ciphertext = primary.encrypt("erp-credential-xyz");
        assertThatThrownBy(() -> wrongKey.decrypt(ciphertext))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to decrypt");

        String tampered = ciphertext.substring(0, ciphertext.length() - 2) + "AA";
        assertThatThrownBy(() -> primary.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Rejects missing, placeholder, or undersized integration encryption keys")
    void failsClosedWhenEncryptionKeyMissingOrWeak() {
        IntegrationSecretCipher missing = new IntegrationSecretCipher("");
        IntegrationSecretCipher placeholder = new IntegrationSecretCipher("<CHANGE_ME_32_BYTE_BASE64_AES_KEY>");
        IntegrationSecretCipher shortKey = new IntegrationSecretCipher("too-short");

        assertThat(missing.isConfigured()).isFalse();
        assertThat(placeholder.isConfigured()).isFalse();
        assertThat(shortKey.isConfigured()).isFalse();

        assertThatThrownBy(() -> missing.encrypt("secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INTEGRATION_ENCRYPTION_KEY");
    }
}
