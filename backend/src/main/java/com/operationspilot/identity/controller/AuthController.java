package com.operationspilot.identity.controller;

import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.response.ApiResponse;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.identity.dto.*;
import com.operationspilot.identity.security.UserPrincipal;
import com.operationspilot.identity.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Unified registration, login, refresh token rotation, and session management")
public class AuthController {

    private static final String REFRESH_COOKIE_NAME = "operationspilot_refresh";

    private final AuthService authService;
    private final List<String> allowedOrigins;

    @Value("${operationspilot.cookie.secure:false}")
    private boolean cookieSecure;

    @Value("${operationspilot.cookie.same-site:Strict}")
    private String cookieSameSite;

    public AuthController(
            AuthService authService,
            @Value("${operationspilot.cors.allowed-origins:http://localhost:5173,http://localhost:3000,http://127.0.0.1:5173,http://localhost:8080}") String allowedOriginsStr) {
        this.authService = authService;
        this.allowedOrigins = Arrays.stream(allowedOriginsStr.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .map(AuthController::normalizeOrigin)
                .toList();
    }

    @PostMapping("/register")
    @Operation(summary = "Register organization owner or commerce user account")
    public ResponseEntity<ApiResponse<AuthResponse>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletResponse response) {
        AuthService.AuthResult result = authService.register(request);
        setRefreshCookie(response, result.getRefreshTokenRaw());
        return ResponseEntity.ok(ApiResponse.success("Registration successful", result.getResponse()));
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate user and issue JWT token")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletResponse response) {
        AuthService.AuthResult result = authService.login(request);
        setRefreshCookie(response, result.getRefreshTokenRaw());
        return ResponseEntity.ok(ApiResponse.success("Login successful", result.getResponse()));
    }

    @PostMapping("/guest")
    @Operation(summary = "Authenticate instantly as demo session for quick evaluation")
    public ResponseEntity<ApiResponse<AuthResponse>> guestLogin(HttpServletResponse response) {
        AuthService.AuthResult result = authService.guestLogin();
        setRefreshCookie(response, result.getRefreshTokenRaw());
        return ResponseEntity.ok(ApiResponse.success("Guest login successful", result.getResponse()));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate refresh token and issue new access token")
    public ResponseEntity<ApiResponse<AuthResponse>> refresh(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        validateCookieCsrfProtection(request, body);
        String token = extractRefreshToken(request, body);
        AuthService.AuthResult result = authService.refreshToken(token);
        setRefreshCookie(response, result.getRefreshTokenRaw());
        return ResponseEntity.ok(ApiResponse.success("Token refreshed successfully", result.getResponse()));
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke active refresh token session")
    public ResponseEntity<ApiResponse<Void>> logout(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (hasRefreshCookie(request) || (body != null && body.get("refreshToken") != null)) {
            validateCookieCsrfProtection(request, body);
        }
        String token = extractRefreshToken(request, body);
        authService.logout(token);
        clearRefreshCookie(response);
        return ResponseEntity.ok(ApiResponse.success("Logged out successfully", null));
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated user profile")
    public ResponseEntity<ApiResponse<UserDto>> getCurrentUser(@AuthenticationPrincipal UserPrincipal principal) {
        if (principal == null) {
            return ResponseEntity.status(401).build();
        }
        UserDto user = authService.getCurrentUser(principal.getId(), TenantContext.getCurrentTenant());
        return ResponseEntity.ok(ApiResponse.success(user));
    }

    private void validateCookieCsrfProtection(HttpServletRequest request, Map<String, String> body) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank() && !isAllowedOrigin(origin)) {
            throw new ApiException("Cross-origin credential request rejected", HttpStatus.FORBIDDEN, "CSRF_ORIGIN_REJECTED");
        }
        String referer = request.getHeader("Referer");
        if ((origin == null || origin.isBlank()) && referer != null && !referer.isBlank() && !isAllowedOrigin(referer)) {
            throw new ApiException("Cross-site referer credential request rejected", HttpStatus.FORBIDDEN, "CSRF_REFERER_REJECTED");
        }

        boolean explicitJsonToken = body != null && body.get("refreshToken") != null && !body.get("refreshToken").isBlank();
        if (!explicitJsonToken) {
            String requestedWith = request.getHeader("X-Requested-With");
            if (requestedWith == null || requestedWith.isBlank()) {
                throw new ApiException(
                        "X-Requested-With header is required for cookie-authenticated session endpoints",
                        HttpStatus.FORBIDDEN,
                        "CSRF_HEADER_REQUIRED"
                );
            }
        }
    }

    private boolean isAllowedOrigin(String rawUrl) {
        String normalized = normalizeOrigin(rawUrl);
        if (normalized == null) {
            return false;
        }
        return allowedOrigins.contains(normalized);
    }

    private static String normalizeOrigin(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return null;
            }
            int port = uri.getPort();
            boolean defaultPort = (port == -1)
                    || ("http".equalsIgnoreCase(scheme) && port == 80)
                    || ("https".equalsIgnoreCase(scheme) && port == 443);
            return scheme.toLowerCase() + "://" + host.toLowerCase() + (defaultPort ? "" : ":" + port);
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean hasRefreshCookie(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return false;
        }
        return Arrays.stream(request.getCookies())
                .anyMatch(c -> REFRESH_COOKIE_NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank());
    }

    private void setRefreshCookie(HttpServletResponse response, String refreshToken) {
        String sameSite = (cookieSameSite == null || cookieSameSite.isBlank()) ? "Strict" : cookieSameSite.trim();
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(sameSite)
                .path("/")
                .maxAge(7 * 24 * 60 * 60L)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        String sameSite = (cookieSameSite == null || cookieSameSite.isBlank()) ? "Strict" : cookieSameSite.trim();
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(sameSite)
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String extractRefreshToken(HttpServletRequest request, Map<String, String> body) {
        if (body != null && body.containsKey("refreshToken") && body.get("refreshToken") != null) {
            return body.get("refreshToken");
        }
        if (request.getCookies() != null) {
            return Arrays.stream(request.getCookies())
                    .filter(c -> REFRESH_COOKIE_NAME.equals(c.getName()))
                    .map(Cookie::getValue)
                    .findFirst()
                    .orElse(null);
        }
        return null;
    }
}
