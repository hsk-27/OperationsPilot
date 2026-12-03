package com.operationspilot.payment.provider;

import com.operationspilot.payment.domain.PaymentStatus;

public record PaymentResult(
        String providerReference,
        PaymentStatus status,
        String errorMessage
) {
    public static PaymentResult success(String providerReference) {
        return new PaymentResult(providerReference, PaymentStatus.SUCCEEDED, null);
    }

    public static PaymentResult failed(String providerReference, String errorMessage) {
        return new PaymentResult(providerReference, PaymentStatus.FAILED, errorMessage);
    }

    public static PaymentResult uncertain(String providerReference, String errorMessage) {
        return new PaymentResult(providerReference, PaymentStatus.UNCERTAIN, errorMessage);
    }
}
