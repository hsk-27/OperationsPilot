package com.operationspilot.common.exception;

import org.springframework.http.HttpStatus;

public class UnauthorizedException extends ApiException {

    public UnauthorizedException(String message) {
        super(message, resolveStatus(message), resolveStatus(message) == HttpStatus.UNAUTHORIZED ? "UNAUTHORIZED" : "ACCESS_DENIED");
    }

    public UnauthorizedException(String message, String code) {
        super(message, HttpStatus.UNAUTHORIZED, code);
    }

    private static HttpStatus resolveStatus(String message) {
        if (message == null) {
            return HttpStatus.FORBIDDEN;
        }
        String lower = message.toLowerCase();
        if (lower.contains("signature") || lower.contains("token") || lower.contains("deactivated")
                || lower.contains("credential") || lower.contains("invalid email")) {
            return HttpStatus.UNAUTHORIZED;
        }
        return HttpStatus.FORBIDDEN;
    }
}
