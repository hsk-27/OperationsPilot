package com.operationspilot.identity;

import com.operationspilot.common.config.ProdSecurityValidator;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.identity.domain.RefreshTokenSession;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.dto.LoginRequest;
import com.operationspilot.identity.repository.RefreshTokenSessionRepository;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.identity.security.JwtTokenProvider;
import com.operationspilot.identity.security.RateLimitingFilter;
import com.operationspilot.identity.service.AuthService;
import com.operationspilot.organization.entity.Organization;
import com.operationspilot.organization.entity.OrganizationMembership;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import com.operationspilot.organization.repository.OrganizationRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityHardeningTest {

    private static final String TEST_SECRET = "test-only-hmac-256-bit-signing-secret-material-2026-xyz";

    @Test
    @DisplayName("JwtTokenProvider rejects weak/blank secrets and tokens without matching issuer")
    void validatesJwtKeyStrengthAndIssuer() {
        assertThatThrownBy(() -> new JwtTokenProvider("", 900000L, 604800000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtTokenProvider("short-secret-under-32-bytes", 900000L, 604800000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtTokenProvider("<CHANGE_ME_256_BIT_JWT_SECRET>", 900000L, 604800000L))
                .isInstanceOf(IllegalArgumentException.class);

        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 900000L, 604800000L);
        String validToken = provider.generateAccessToken(UUID.randomUUID(), "user@opspilot.io", UUID.randomUUID(), "OWNER");
        assertThat(provider.validateToken(validToken)).isTrue();
        assertThat(provider.getClaims(validToken).getIssuer()).isEqualTo(JwtTokenProvider.ISSUER);

        SecretKey rawKey = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
        String wrongIssuerToken = Jwts.builder()
                .issuer("external-untrusted-service")
                .subject(UUID.randomUUID().toString())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(rawKey)
                .compact();

        assertThat(provider.validateToken(wrongIssuerToken)).isFalse();
    }

    @Test
    @DisplayName("AuthService uses CSPRNG refresh tokens and blocks deactivated users on refresh")
    void enforcesHighEntropyRefreshAndBlocksDisabledUserOnRefresh() {
        UserRepository userRepo = mock(UserRepository.class);
        OrganizationRepository orgRepo = mock(OrganizationRepository.class);
        OrganizationMembershipRepository memRepo = mock(OrganizationMembershipRepository.class);
        RefreshTokenSessionRepository tokenRepo = mock(RefreshTokenSessionRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtTokenProvider tokenProvider = new JwtTokenProvider(TEST_SECRET, 900000L, 604800000L);

        AuthService authService = new AuthService(userRepo, orgRepo, memRepo, tokenRepo, encoder, tokenProvider);

        UUID userId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        User activeUser = new User(userId, "ops@opspilot.io", "hash", "Ops User", Role.OPERATOR);
        Organization org = new Organization("Ops Corp", "ops-corp");
        org.setId(orgId);

        when(userRepo.findByEmailIgnoreCase("ops@opspilot.io")).thenReturn(Optional.of(activeUser));
        when(encoder.matches("Password123!", "hash")).thenReturn(true);
        when(memRepo.findByUserId(userId)).thenReturn(List.of(new OrganizationMembership(orgId, userId, Role.OPERATOR)));
        when(orgRepo.findById(orgId)).thenReturn(Optional.of(org));
        when(userRepo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tokenRepo.save(any(RefreshTokenSession.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthService.AuthResult result = authService.login(new LoginRequest("ops@opspilot.io", "Password123!"));
        String refreshToken = result.getRefreshTokenRaw();
        assertThat(refreshToken).hasSize(43); // 32-byte URL-safe Base64 without padding

        User disabledUser = new User(userId, "ops@opspilot.io", "hash", "Ops User", Role.OPERATOR);
        disabledUser.setEnabled(false);

        String hash = JwtTokenProvider.hashToken(refreshToken);
        RefreshTokenSession session = new RefreshTokenSession(userId, hash, Instant.now().plusSeconds(3600));
        when(tokenRepo.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(session));
        when(userRepo.findById(userId)).thenReturn(Optional.of(disabledUser));

        assertThatThrownBy(() -> authService.refreshToken(refreshToken))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("deactivated");

        verify(tokenRepo).revokeAllByUserId(eq(userId), any(Instant.class));
    }

    @Test
    @DisplayName("ProdSecurityValidator fails immediately on default/weak DB, JWT, webhook, or encryption secrets")
    void validatesProdSecuritySettings() {
        String strongDb = "prod-db-credential-9918";
        String strongJwt = "prod-jwt-signing-key-64-chars-random-value-00000000000000001";
        String strongWebhook = "whsec_prod_9182736455_non_default";
        String strongAes = "aW50ZWdyYXRpb24tcHJvZHVjdGlvbi0zMmJ5dGUtYWVz"; // 32 bytes base64 = 44 chars -> Wait check exact decoded 32 bytes below!
        String exact32ByteB64 = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="; // base64 for 32 ASCII bytes ("0123456789abcdef0123456789abcdef")

        ProdSecurityValidator valid = new ProdSecurityValidator(strongDb, strongJwt, strongWebhook, exact32ByteB64);
        assertThatCode(valid::validateProductionConfiguration).doesNotThrowAnyException();

        assertThatThrownBy(() -> new ProdSecurityValidator("operationspilot_secret", strongJwt, strongWebhook, exact32ByteB64)
                .validateProductionConfiguration()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ProdSecurityValidator(strongDb, "short", strongWebhook, exact32ByteB64)
                .validateProductionConfiguration()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ProdSecurityValidator(strongDb, strongJwt, "whsec_test_mock_secret_key_12345", exact32ByteB64)
                .validateProductionConfiguration()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ProdSecurityValidator(strongDb, strongJwt, strongWebhook, "local-dev-only-aes256-integration-secret-key-2026")
                .validateProductionConfiguration()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("RateLimitingFilter throttles guest auth, refresh, and integration probe routes independently")
    void throttlesSensitiveEndpointsIndependently() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();
        ReflectionTestUtils.setField(filter, "authLimitPerMinute", 2);
        ReflectionTestUtils.setField(filter, "refreshLimitPerMinute", 2);
        ReflectionTestUtils.setField(filter, "integrationTestLimitPerMinute", 2);

        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/auth/guest"), res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse guestBlocked = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/auth/guest"), guestBlocked, new MockFilterChain());
        assertThat(guestBlocked.getStatus()).isEqualTo(429);
        assertThat(guestBlocked.getHeader("Retry-After")).isEqualTo("60");

        // Refresh bucket stays isolated per group
        MockHttpServletResponse refreshOk = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/auth/refresh"), refreshOk, new MockFilterChain());
        assertThat(refreshOk.getStatus()).isEqualTo(200);

        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/integrations/" + UUID.randomUUID() + "/test"),
                    res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse testBlocked = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("POST", "/api/v1/integrations/" + UUID.randomUUID() + "/test"),
                testBlocked, new MockFilterChain());
        assertThat(testBlocked.getStatus()).isEqualTo(429);
    }
}
