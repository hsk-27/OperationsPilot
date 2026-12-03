package com.operationspilot.identity.controller;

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
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Unified registration, login, refresh token rotation, and session management")
public class AuthController {

    private static final String REFRESH_COOKIE_NAME = "operationspilot_refresh";

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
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

    private void setRefreshCookie(HttpServletResponse response, String refreshToken) {
        Cookie cookie = new Cookie(REFRESH_COOKIE_NAME, refreshToken);
        cookie.setHttpOnly(true);
        cookie.setPath("/");
        cookie.setMaxAge(7 * 24 * 60 * 60);
        response.addCookie(cookie);
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        Cookie cookie = new Cookie(REFRESH_COOKIE_NAME, "");
        cookie.setHttpOnly(true);
        cookie.setPath("/");
        cookie.setMaxAge(0);
        response.addCookie(cookie);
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
