package com.operationspilot.identity;

import com.operationspilot.audit.service.AuditService;
import com.operationspilot.common.exception.ConflictException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.identity.domain.RefreshTokenSession;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.dto.LoginRequest;
import com.operationspilot.identity.dto.RegisterRequest;
import com.operationspilot.identity.repository.RefreshTokenSessionRepository;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.identity.security.JwtTokenProvider;
import com.operationspilot.identity.service.AuthService;
import com.operationspilot.organization.entity.Organization;
import com.operationspilot.organization.entity.OrganizationMembership;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import com.operationspilot.organization.repository.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuthServiceTest {

    private UserRepository userRepository;
    private OrganizationRepository organizationRepository;
    private OrganizationMembershipRepository membershipRepository;
    private RefreshTokenSessionRepository refreshTokenRepository;
    private AuditService auditService;
    private PasswordEncoder passwordEncoder;
    private JwtTokenProvider tokenProvider;
    private AuthService authService;

    private User foundUser;
    private List<OrganizationMembership> foundMemberships;
    private Organization foundOrganization;
    private RefreshTokenSession foundRefreshToken;
    private List<RefreshTokenSession> savedRefreshTokens;
    private boolean revokeAllCalled;
    private UUID revokedUserId;

    @BeforeEach
    void setUp() {
        foundUser = null;
        foundMemberships = List.of();
        foundOrganization = new Organization("Enterprise Logistics", "enterprise-logistics");
        foundOrganization.setId(UUID.randomUUID());
        foundRefreshToken = null;
        savedRefreshTokens = new ArrayList<>();
        revokeAllCalled = false;
        revokedUserId = null;

        userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> {
                    if ("existsByEmailIgnoreCase".equals(method.getName())) return false;
                    if ("save".equals(method.getName())) {
                        User u = (User) args[0];
                        if (u.getId() == null) u.setId(UUID.randomUUID());
                        return u;
                    }
                    if ("findByEmailIgnoreCase".equals(method.getName())) return Optional.ofNullable(foundUser);
                    if ("findById".equals(method.getName())) return Optional.ofNullable(foundUser);
                    return null;
                }
        );

        Map<UUID, Organization> organizationStore = new HashMap<>();
        organizationStore.put(foundOrganization.getId(), foundOrganization);
        organizationRepository = (OrganizationRepository) Proxy.newProxyInstance(
                OrganizationRepository.class.getClassLoader(),
                new Class<?>[]{OrganizationRepository.class},
                (proxy, method, args) -> {
                    if ("existsBySlug".equals(method.getName())) return false;
                    if ("save".equals(method.getName())) {
                        Organization org = (Organization) args[0];
                        if (org.getId() == null) org.setId(UUID.randomUUID());
                        foundOrganization = org;
                        organizationStore.put(org.getId(), org);
                        return org;
                    }
                    if ("findAll".equals(method.getName())) {
                        return foundOrganization != null ? List.of(foundOrganization) : Collections.emptyList();
                    }
                    if ("findById".equals(method.getName())) {
                        return Optional.ofNullable(organizationStore.get(args[0]));
                    }
                    return null;
                }
        );

        membershipRepository = (OrganizationMembershipRepository) Proxy.newProxyInstance(
                OrganizationMembershipRepository.class.getClassLoader(),
                new Class<?>[]{OrganizationMembershipRepository.class},
                (proxy, method, args) -> {
                    if ("save".equals(method.getName())) return args[0];
                    if ("findByUserId".equals(method.getName())) return foundMemberships;
                    if ("findByOrganizationIdAndUserId".equals(method.getName())) {
                        return foundMemberships.stream()
                                .filter(m -> m.getOrganizationId().equals(args[0]) && m.getUserId().equals(args[1]))
                                .findFirst();
                    }
                    return null;
                }
        );

        refreshTokenRepository = (RefreshTokenSessionRepository) Proxy.newProxyInstance(
                RefreshTokenSessionRepository.class.getClassLoader(),
                new Class<?>[]{RefreshTokenSessionRepository.class},
                (proxy, method, args) -> {
                    if ("findByTokenHash".equals(method.getName()) || "findByTokenHashForUpdate".equals(method.getName())) {
                        return Optional.ofNullable(foundRefreshToken);
                    }
                    if ("save".equals(method.getName())) {
                        RefreshTokenSession session = (RefreshTokenSession) args[0];
                        if (session.getId() == null) session.setId(UUID.randomUUID());
                        savedRefreshTokens.add(session);
                        return session;
                    }
                    if ("revokeAllByUserId".equals(method.getName())) {
                        revokeAllCalled = true;
                        revokedUserId = (UUID) args[0];
                        return 1;
                    }
                    return args != null && args.length > 0 ? args[0] : null;
                }
        );

        auditService = mock(AuditService.class);

        passwordEncoder = new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return "encoded_" + rawPassword;
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return ("encoded_" + rawPassword).equals(encodedPassword);
            }
        };

        tokenProvider = new JwtTokenProvider(
                "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970",
                900000L,
                604800000L
        );

        authService = new AuthService(
                userRepository,
                organizationRepository,
                membershipRepository,
                refreshTokenRepository,
                passwordEncoder,
                tokenProvider,
                auditService
        );
    }

    @Test
    @DisplayName("Organization registration creates tenant organization and assigns OWNER role")
    void testOrganizationRegistration() {
        RegisterRequest req = new RegisterRequest("jane@enterprise.com", "Password123!", "Jane", "Doe", "Enterprise Logistics");

        AuthService.AuthResult result = authService.register(req);

        assertNotNull(result.getResponse().getAccessToken());
        assertEquals("jane@enterprise.com", result.getResponse().getUser().getEmail());
        assertEquals(Role.OWNER, result.getResponse().getUser().getRole());
        assertEquals("Enterprise Logistics", result.getResponse().getOrganization().getName());
    }

    @Test
    @DisplayName("Commerce registration creates customer user and attaches default role")
    void testCustomerRegistration() {
        RegisterRequest req = new RegisterRequest("john@example.com", "Password123!", "John Doe", Role.CUSTOMER);

        AuthService.AuthResult result = authService.register(req);

        assertNotNull(result.getResponse().getAccessToken());
        assertEquals("john@example.com", result.getResponse().getEmail());
        assertEquals(Role.CUSTOMER, result.getResponse().getRole());
        verify(auditService).recordAction(any(UUID.class), eq("USER_REGISTERED"), eq("User"), any(String.class), any(String.class), isNull());
    }

    @Test
    @DisplayName("Commerce registration rejects self-registering as ADMIN or OWNER without organization")
    void shouldRejectAdminSelfRegistration() {
        RegisterRequest req = new RegisterRequest("admin@example.com", "Password123!", "Admin User", Role.ADMIN);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Cannot self-register as an administrator");
    }

    @Test
    @DisplayName("User login validates credentials and returns authenticated profile")
    void testLogin() {
        LoginRequest req = new LoginRequest("jane@enterprise.com", "Password123!");

        UUID userId = UUID.randomUUID();
        User user = new User("jane@enterprise.com", "encoded_Password123!", "Jane", "Doe");
        user.setId(userId);
        foundUser = user;
        foundMemberships = List.of(new OrganizationMembership(foundOrganization.getId(), userId, Role.OWNER));

        AuthService.AuthResult result = authService.login(req);

        assertNotNull(result.getResponse().getAccessToken());
        assertEquals(Role.OWNER, result.getResponse().getUser().getRole());
    }

    @Test
    @DisplayName("Refresh keeps the organization selected at login")
    void refreshPreservesSelectedOrganization() {
        UUID userId = UUID.randomUUID();
        User user = new User("multi@example.com", "encoded_Password123!", "Multi Org", "User");
        user.setId(userId);
        foundUser = user;
        UUID firstOrganizationId = foundOrganization.getId();

        Organization secondOrganization = new Organization("Second Workspace", "second-workspace");
        secondOrganization.setId(UUID.randomUUID());
        organizationRepository.save(secondOrganization);
        foundMemberships = List.of(
                new OrganizationMembership(firstOrganizationId, userId, Role.OWNER),
                new OrganizationMembership(secondOrganization.getId(), userId, Role.OPERATOR)
        );

        LoginRequest request = new LoginRequest("multi@example.com", "Password123!");
        request.setOrganizationId(secondOrganization.getId());
        AuthService.AuthResult loginResult = authService.login(request);
        RefreshTokenSession issuedSession = savedRefreshTokens.getLast();
        assertEquals(secondOrganization.getId(), issuedSession.getOrganizationId());

        foundRefreshToken = issuedSession;
        AuthService.AuthResult refreshResult = authService.refreshToken(loginResult.getRefreshTokenRaw());

        assertEquals(secondOrganization.getId(), refreshResult.getResponse().getOrganization().getId());
        assertEquals(Role.OPERATOR, refreshResult.getResponse().getUser().getRole());
        assertEquals(secondOrganization.getId(), savedRefreshTokens.getLast().getOrganizationId());
    }

    @Test
    @DisplayName("Login rejects invalid credentials with 401 Unauthorized")
    void shouldRejectInvalidCredentials() {
        LoginRequest req = new LoginRequest("john@example.com", "WrongPassword");
        User user = new User(UUID.randomUUID(), "john@example.com", "encoded_Correct", "John Doe", Role.CUSTOMER);
        foundUser = user;

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid email or password");
    }

    @Test
    @DisplayName("Guest login authenticates default operational user without credentials")
    void testGuestLogin() {
        UUID userId = UUID.randomUUID();
        User adminUser = new User("admin@opspilot.io", "encoded_Password123!", "Eleanor", "Vance");
        adminUser.setId(userId);
        foundUser = adminUser;
        foundMemberships = List.of(new OrganizationMembership(foundOrganization.getId(), userId, Role.OWNER));

        AuthService.AuthResult result = authService.guestLogin();

        assertNotNull(result.getResponse().getAccessToken());
        assertNotNull(result.getResponse().getUser());
        assertEquals("admin@opspilot.io", result.getResponse().getUser().getEmail());
        assertEquals(Role.OWNER, result.getResponse().getUser().getRole());
    }

    @Test
    @DisplayName("Refresh token detects revoked replay and revokes all user sessions")
    void shouldDetectTokenReuseAndRevokeAllSessions() {
        String rawToken = "stolen-refresh-token";
        String tokenHash = JwtTokenProvider.hashToken(rawToken);
        UUID userId = UUID.randomUUID();

        RefreshTokenSession revokedToken = new RefreshTokenSession(userId, tokenHash, Instant.now().plusSeconds(3600));
        revokedToken.setId(UUID.randomUUID());
        revokedToken.revoke();
        foundRefreshToken = revokedToken;

        assertThatThrownBy(() -> authService.refreshToken(rawToken))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Token reuse detected");

        assertTrue(revokeAllCalled);
        assertEquals(userId, revokedUserId);
        verify(auditService).recordAction(eq(userId), eq("SECURITY_ALERT_TOKEN_REUSE"), eq("RefreshTokenSession"), eq(revokedToken.getId().toString()), any(String.class), isNull());
    }
}
