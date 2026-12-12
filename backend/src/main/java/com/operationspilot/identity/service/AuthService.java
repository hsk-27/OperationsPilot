package com.operationspilot.identity.service;

import com.operationspilot.audit.service.AuditService;
import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.exception.ConflictException;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.identity.domain.RefreshTokenSession;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.dto.*;
import com.operationspilot.identity.repository.RefreshTokenSessionRepository;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.identity.security.JwtTokenProvider;
import com.operationspilot.organization.dto.OrganizationDto;
import com.operationspilot.organization.entity.Organization;
import com.operationspilot.organization.entity.OrganizationMembership;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import com.operationspilot.organization.repository.OrganizationRepository;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.domain.SellerStatus;
import com.operationspilot.seller.repository.SellerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final RefreshTokenSessionRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final AuditService auditService;
    private SellerRepository sellerRepository;
    private boolean guestLoginEnabled = true;

    public AuthService(
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            RefreshTokenSessionRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider tokenProvider) {
        this(userRepository, organizationRepository, membershipRepository, refreshTokenRepository, passwordEncoder, tokenProvider, null);
    }

    @Autowired
    public AuthService(
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            RefreshTokenSessionRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider tokenProvider,
            @Autowired(required = false) AuditService auditService) {
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
        this.auditService = auditService;
    }

    @Autowired(required = false)
    public void setSellerRepository(SellerRepository sellerRepository) {
        this.sellerRepository = sellerRepository;
    }

    @Value("${operationspilot.demo.guest-login-enabled:true}")
    public void setGuestLoginEnabled(boolean guestLoginEnabled) {
        this.guestLoginEnabled = guestLoginEnabled;
    }

    @Transactional
    public AuthResult register(RegisterRequest request) {
        String normalizedEmail = request.getEmail().toLowerCase().trim();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("User already exists with email: " + normalizedEmail);
        }

        boolean isOrgRegistration = request.getOrganizationName() != null && !request.getOrganizationName().isBlank();
        User user;
        Organization org = null;
        Role effectiveRole;

        if (isOrgRegistration) {
            String first = request.getFirstName() != null && !request.getFirstName().isBlank()
                    ? request.getFirstName().trim() : "Organization";
            String last = request.getLastName() != null && !request.getLastName().isBlank()
                    ? request.getLastName().trim() : "Owner";
            effectiveRole = Role.OWNER;

            user = new User(normalizedEmail, passwordEncoder.encode(request.getPassword()), first, last);
            user.setRole(effectiveRole);
            user = userRepository.save(user);

            String baseSlug = request.getOrganizationName().toLowerCase()
                    .replaceAll("[^a-z0-9]", "-")
                    .replaceAll("-+", "-")
                    .replaceAll("^-|-$", "");
            if (baseSlug.isBlank()) baseSlug = "org";
            String slug = baseSlug;
            int counter = 1;
            while (organizationRepository.existsBySlug(slug)) {
                slug = baseSlug + "-" + counter++;
            }

            org = organizationRepository.save(new Organization(request.getOrganizationName().trim(), slug));
            membershipRepository.save(new OrganizationMembership(org.getId(), user.getId(), effectiveRole));
        } else {
            effectiveRole = request.getRole() != null ? request.getRole() : Role.CUSTOMER;
            if (effectiveRole != Role.CUSTOMER && effectiveRole != Role.SELLER) {
                throw new ConflictException("Cannot self-register as an administrator or owner without creating an organization");
            }
            String fullName = request.getFullName() != null && !request.getFullName().isBlank()
                    ? request.getFullName().trim()
                    : ((request.getFirstName() != null ? request.getFirstName() : "") + " " +
                       (request.getLastName() != null ? request.getLastName() : "")).trim();
            if (fullName.isBlank()) fullName = "Commerce User";

            user = userRepository.save(new User(UUID.randomUUID(), normalizedEmail, passwordEncoder.encode(request.getPassword()), fullName, effectiveRole));
            if (effectiveRole == Role.SELLER && sellerRepository != null) {
                String baseStoreName = fullName + " Store";
                String candidateStoreName = baseStoreName;
                if (sellerRepository.existsByStoreName(candidateStoreName)) {
                    candidateStoreName = baseStoreName + " " + user.getId().toString().substring(0, 6);
                }
                sellerRepository.save(new Seller(UUID.randomUUID(), user, candidateStoreName, normalizedEmail, SellerStatus.ACTIVE));
            }
        }

        recordAudit(user.getId(), "USER_REGISTERED", "User", user.getId().toString(),
                "Registered account with role " + effectiveRole);
        log.info("Registered new user {} with role {}", user.getEmail(), effectiveRole);

        return buildAuthResult(user, org, effectiveRole);
    }

    @Transactional
    public AuthResult login(LoginRequest request) {
        String normalizedEmail = request.getEmail().toLowerCase().trim();
        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new UnauthorizedException("Invalid email or password", "INVALID_CREDENTIALS"));

        if (!user.isEnabled()) {
            throw new UnauthorizedException("Account is deactivated");
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password", "INVALID_CREDENTIALS");
        }

        List<OrganizationMembership> memberships = membershipRepository.findByUserId(user.getId());
        Organization org = null;
        Role effectiveRole = user.getRole();

        if (!memberships.isEmpty()) {
            OrganizationMembership selectedMembership;
            if (request.getOrganizationId() != null) {
                selectedMembership = memberships.stream()
                        .filter(m -> m.getOrganizationId().equals(request.getOrganizationId())
                                && "ACTIVE".equalsIgnoreCase(m.getStatus()))
                        .findFirst()
                        .orElseThrow(() -> new UnauthorizedException("User is not an active member of the requested organization", "INVALID_ORGANIZATION"));
            } else {
                selectedMembership = memberships.stream()
                        .filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                        .findFirst()
                        .orElseThrow(() -> new UnauthorizedException("User has no active organization memberships", "NO_ORGANIZATION_MEMBERSHIP"));
            }
            effectiveRole = selectedMembership.getRole();
            org = organizationRepository.findById(selectedMembership.getOrganizationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", selectedMembership.getOrganizationId()));
        } else if (request.getOrganizationId() != null) {
            throw new UnauthorizedException("User has no organization memberships", "NO_ORGANIZATION_MEMBERSHIP");
        }

        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        recordAudit(user.getId(), "LOGIN_SUCCESS", "User", user.getId().toString(), "User logged in");
        return buildAuthResult(user, org, effectiveRole);
    }

    @Transactional
    public AuthResult guestLogin() {
        if (!guestLoginEnabled) {
            throw new ApiException("Demo guest login is disabled in this environment", HttpStatus.FORBIDDEN, "GUEST_LOGIN_DISABLED");
        }
        User user = userRepository.findByEmailIgnoreCase("admin@opspilot.io")
                .or(() -> userRepository.findByEmailIgnoreCase("guest@opspilot.io"))
                .orElseGet(() -> {
                    Organization org = organizationRepository.findAll().stream().findFirst()
                            .orElseGet(() -> organizationRepository.save(new Organization("Demo Organization", "demo-org")));
                    User newUser = new User("guest@opspilot.io", passwordEncoder.encode("Guest123!"), "Guest", "Operator");
                    newUser.setRole(Role.OWNER);
                    newUser = userRepository.save(newUser);
                    membershipRepository.save(new OrganizationMembership(org.getId(), newUser.getId(), Role.OWNER));
                    return newUser;
                });

        if (!user.isEnabled()) {
            throw new UnauthorizedException("Account is deactivated");
        }

        List<OrganizationMembership> memberships = membershipRepository.findByUserId(user.getId());
        OrganizationMembership selectedMembership = memberships.isEmpty()
                ? membershipRepository.findAll().stream().filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus())).findFirst()
                    .orElseThrow(() -> new ApiException("No organization found", HttpStatus.INTERNAL_SERVER_ERROR, "NO_ORGANIZATION"))
                : memberships.stream().filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus())).findFirst()
                    .orElseThrow(() -> new UnauthorizedException("User has no active organization memberships", "NO_ORGANIZATION_MEMBERSHIP"));

        Organization org = organizationRepository.findById(selectedMembership.getOrganizationId())
                .orElseThrow(() -> new ResourceNotFoundException("Organization", selectedMembership.getOrganizationId()));

        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        return buildAuthResult(user, org, selectedMembership.getRole());
    }

    @Transactional(noRollbackFor = UnauthorizedException.class)
    public AuthResult refreshToken(String refreshTokenRaw) {
        if (refreshTokenRaw == null || refreshTokenRaw.isBlank()) {
            throw new UnauthorizedException("Refresh token is required", "MISSING_REFRESH_TOKEN");
        }

        String hash = JwtTokenProvider.hashToken(refreshTokenRaw);
        RefreshTokenSession session = refreshTokenRepository.findByTokenHashForUpdate(hash)
                .orElseThrow(() -> new UnauthorizedException("Invalid or expired refresh token", "INVALID_REFRESH_TOKEN"));

        if (session.isRevoked()) {
            log.warn("Detected reuse of revoked refresh token for user {}. Invalidating all sessions.", session.getUserId());
            refreshTokenRepository.revokeAllByUserId(session.getUserId(), Instant.now());
            recordAudit(session.getUserId(), "SECURITY_ALERT_TOKEN_REUSE", "RefreshTokenSession", session.getId().toString(),
                    "Revoked refresh token replay detected");
            throw new UnauthorizedException("Security violation: Token reuse detected", "TOKEN_REUSE_DETECTED");
        }

        if (session.isExpired()) {
            session.revoke();
            refreshTokenRepository.save(session);
            throw new UnauthorizedException("Refresh token has expired", "REFRESH_TOKEN_EXPIRED");
        }

        session.revoke();
        refreshTokenRepository.save(session);

        User user = userRepository.findById(session.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException("User", session.getUserId()));
        if (!user.isEnabled()) {
            refreshTokenRepository.revokeAllByUserId(user.getId(), Instant.now());
            throw new UnauthorizedException("Account is deactivated");
        }

        List<OrganizationMembership> memberships = membershipRepository.findByUserId(user.getId());
        Organization org = null;
        Role effectiveRole = user.getRole();
        if (session.getOrganizationId() != null) {
            OrganizationMembership selectedMembership = membershipRepository
                    .findByOrganizationIdAndUserId(session.getOrganizationId(), user.getId())
                    .filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                    .orElseThrow(() -> new UnauthorizedException("User is no longer an active member of the selected organization", "INVALID_ORGANIZATION"));
            effectiveRole = selectedMembership.getRole();
            org = organizationRepository.findById(selectedMembership.getOrganizationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", selectedMembership.getOrganizationId()));
        } else if (!memberships.isEmpty()) {
            var activeMembership = memberships.stream()
                    .filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                    .findFirst()
                    .orElseThrow(() -> new UnauthorizedException("User has no active organization memberships", "NO_ORGANIZATION_MEMBERSHIP"));
            effectiveRole = activeMembership.getRole();
            org = organizationRepository.findById(activeMembership.getOrganizationId())
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", activeMembership.getOrganizationId()));
        }

        return buildAuthResult(user, org, effectiveRole);
    }

    @Transactional
    public void logout(String refreshTokenRaw) {
        if (refreshTokenRaw != null && !refreshTokenRaw.isBlank()) {
            String hash = JwtTokenProvider.hashToken(refreshTokenRaw);
            refreshTokenRepository.findByTokenHash(hash).ifPresent(session -> {
                session.revoke();
                refreshTokenRepository.save(session);
                recordAudit(session.getUserId(), "LOGOUT", "RefreshTokenSession", session.getId().toString(),
                        "User logged out");
            });
        }
    }

    @Transactional(readOnly = true)
    public UserDto getCurrentUser(UUID userId, UUID organizationId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));

        Role role = user.getRole();
        if (organizationId != null) {
            var membership = membershipRepository.findByOrganizationIdAndUserId(organizationId, userId);
            if (membership.isPresent() && "ACTIVE".equalsIgnoreCase(membership.get().getStatus())) {
                role = membership.get().getRole();
            }
        }
        return UserDto.from(user, role, organizationId);
    }

    private AuthResult buildAuthResult(User user, Organization org, Role effectiveRole) {
        UUID orgId = org != null ? org.getId() : null;
        String accessToken = tokenProvider.generateAccessToken(user.getId(), user.getEmail(), orgId, effectiveRole.name());
        byte[] randomBytes = new byte[32];
        SECURE_RANDOM.nextBytes(randomBytes);
        String refreshTokenRaw = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

        String hash = JwtTokenProvider.hashToken(refreshTokenRaw);
        Instant expiresAt = Instant.now().plusMillis(tokenProvider.getRefreshExpirationMs());
        refreshTokenRepository.save(new RefreshTokenSession(user.getId(), orgId, hash, expiresAt));

        AuthResponse response = new AuthResponse(
                accessToken,
                refreshTokenRaw,
                tokenProvider.getAccessExpirationMs(),
                UserDto.from(user, effectiveRole, orgId),
                org != null ? OrganizationDto.from(org) : null
        );
        return new AuthResult(response, refreshTokenRaw);
    }

    private void recordAudit(UUID userId, String action, String resourceType, String resourceId, String details) {
        if (auditService != null) {
            auditService.recordAction(userId, action, resourceType, resourceId, details, null);
        }
    }

    public static class AuthResult {
        private final AuthResponse response;
        private final String refreshTokenRaw;

        public AuthResult(AuthResponse response, String refreshTokenRaw) {
            this.response = response;
            this.refreshTokenRaw = refreshTokenRaw;
        }

        public AuthResponse getResponse() { return response; }
        public String getRefreshTokenRaw() { return refreshTokenRaw; }
    }
}
