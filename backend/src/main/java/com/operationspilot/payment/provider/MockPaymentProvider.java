package com.operationspilot.payment.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class MockPaymentProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentProvider.class);

    private final String webhookSecret;
    private final Map<String, PaymentResult> simulatedLedger = new ConcurrentHashMap<>();
    private final Map<String, PaymentResult> idempotencyLedger = new ConcurrentHashMap<>();

    // Test simulation switches
    private volatile boolean simulateTimeout = false;
    private volatile boolean simulateFailure = false;

    public MockPaymentProvider(@Value("${operationspilot.payment.webhook-secret:}") String webhookSecret) {
        this.webhookSecret = webhookSecret != null ? webhookSecret : "";
    }

    @Override
    public String getProviderName() {
        return "MOCK_GATEWAY";
    }

    @Override
    public PaymentResult initiatePayment(PaymentRequest request) {
        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            PaymentResult existing = idempotencyLedger.get(request.idempotencyKey());
            if (existing != null) {
                log.info("MockPaymentProvider: Returning idempotent result {} for order {} (key={})",
                        existing.providerReference(), request.orderNumber(), request.idempotencyKey());
                return existing;
            }
        }

        String reference = "PAY-MOCK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        PaymentResult result;

        if (simulateTimeout) {
            log.warn("MockPaymentProvider: Simulating network timeout for order {} ({}) [customer={}]",
                    request.orderNumber(), request.orderId(), request.customerEmail());
            result = PaymentResult.uncertain(reference, "Gateway read timeout. Outcome uncertain.");
        } else if (simulateFailure) {
            log.info("MockPaymentProvider: Simulating payment decline for order {} ({}) [customer={}]",
                    request.orderNumber(), request.orderId(), request.customerEmail());
            result = PaymentResult.failed(reference, "Card declined: Insufficient funds");
        } else {
            log.info("MockPaymentProvider: Payment initiated for order {} ({}) [customer={}] with ref {}",
                    request.orderNumber(), request.orderId(), request.customerEmail(), reference);
            result = PaymentResult.success(reference);
        }

        simulatedLedger.put(reference, result);
        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            idempotencyLedger.putIfAbsent(request.idempotencyKey(), result);
        }
        return result;
    }

    @Override
    public PaymentResult queryPaymentStatus(String providerReference) {
        PaymentResult existing = simulatedLedger.get(providerReference);
        if (existing != null) {
            // Reconcile uncertain to succeeded if investigated
            if (existing.status() == com.operationspilot.payment.domain.PaymentStatus.UNCERTAIN) {
                PaymentResult reconciled = PaymentResult.success(providerReference);
                simulatedLedger.put(providerReference, reconciled);
                return reconciled;
            }
            return existing;
        }
        return PaymentResult.success(providerReference);
    }

    @Override
    public RefundResult initiateRefund(RefundRequest request) {
        if (request.amount() == null || request.amount().signum() <= 0
                || request.providerPaymentReference() == null || request.providerPaymentReference().isBlank()) {
            log.warn("MockPaymentProvider: Rejected refund for payment {} (ref={}): invalid parameters",
                    request.paymentId(), request.providerPaymentReference());
            return RefundResult.failure("Invalid refund request: provider payment reference and positive amount are required");
        }

        String refundRef = "REF-MOCK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        log.info("MockPaymentProvider: Refund {} executed for payment {} (providerRef={}) amount={} {} reason='{}'",
                refundRef, request.paymentId(), request.providerPaymentReference(),
                request.amount(), request.currency(), request.reason());
        return RefundResult.success(refundRef);
    }

    @Override
    public boolean verifyWebhookSignature(String payload, String signatureHeader) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }
        String computedSignature = generateSignature(payload);
        return MessageDigestComparison(computedSignature, signatureHeader);
    }

    @Override
    public String generateSignature(String payload) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must be configured for webhook signing/verification");
        }
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            hmac.init(secretKey);
            byte[] bytes = hmac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Failed to calculate HMAC signature", e);
        }
    }

    private boolean MessageDigestComparison(String a, String b) {
        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(aBytes, bBytes);
    }

    // Test control helpers
    public void setSimulateTimeout(boolean simulateTimeout) {
        this.simulateTimeout = simulateTimeout;
    }

    public void setSimulateFailure(boolean simulateFailure) {
        this.simulateFailure = simulateFailure;
    }
}
