package com.operationspilot.payment;

import com.operationspilot.payment.domain.PaymentStatus;
import com.operationspilot.payment.provider.MockPaymentProvider;
import com.operationspilot.payment.provider.PaymentRequest;
import com.operationspilot.payment.provider.PaymentResult;
import com.operationspilot.payment.provider.RefundRequest;
import com.operationspilot.payment.provider.RefundResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MockPaymentProviderTest {

    private MockPaymentProvider provider;

    @BeforeEach
    void setUp() {
        provider = new MockPaymentProvider("test-secret-12345");
    }

    @Test
    @DisplayName("Should successfully verify valid HMAC-SHA256 webhook signature")
    void shouldVerifyValidSignature() {
        String payload = "{\"eventId\":\"evt_123\",\"status\":\"success\"}";
        String signature = provider.generateSignature(payload);

        assertThat(provider.verifyWebhookSignature(payload, signature)).isTrue();
    }

    @Test
    @DisplayName("Should reject invalid or tampered webhook signature")
    void shouldRejectTamperedSignature() {
        String payload = "{\"eventId\":\"evt_123\",\"status\":\"success\"}";
        String forgedSignature = "abcdef0123456789";

        assertThat(provider.verifyWebhookSignature(payload, forgedSignature)).isFalse();
    }

    @Test
    @DisplayName("Should return UNCERTAIN outcome when network timeout simulation is enabled")
    void shouldSimulateNetworkTimeout() {
        provider.setSimulateTimeout(true);
        PaymentRequest request = new PaymentRequest(UUID.randomUUID(), "ORD-1", BigDecimal.TEN, "USD", "c@c.com", "key-1");

        PaymentResult result = provider.initiatePayment(request);

        assertThat(result.status()).isEqualTo(PaymentStatus.UNCERTAIN);
        assertThat(result.errorMessage()).contains("Gateway read timeout");
    }

    @Test
    @DisplayName("Should return FAILED outcome when card decline simulation is enabled")
    void shouldSimulatePaymentDecline() {
        provider.setSimulateFailure(true);
        PaymentRequest request = new PaymentRequest(UUID.randomUUID(), "ORD-2", BigDecimal.TEN, "USD", "c@c.com", "key-2");

        PaymentResult result = provider.initiatePayment(request);

        assertThat(result.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.errorMessage()).contains("Card declined");
    }

    @Test
    @DisplayName("Idempotency: Should return cached PaymentResult for duplicate idempotency key")
    void shouldReplaySamePaymentResultForIdenticalIdempotencyKey() {
        PaymentRequest first = new PaymentRequest(UUID.randomUUID(), "ORD-3", BigDecimal.TEN, "USD", "c@c.com", "idem-pay-001");
        PaymentRequest replay = new PaymentRequest(UUID.randomUUID(), "ORD-3", BigDecimal.TEN, "USD", "c@c.com", "idem-pay-001");
        PaymentRequest distinct = new PaymentRequest(UUID.randomUUID(), "ORD-4", BigDecimal.TEN, "USD", "c@c.com", "idem-pay-002");

        PaymentResult res1 = provider.initiatePayment(first);
        PaymentResult res2 = provider.initiatePayment(replay);
        PaymentResult res3 = provider.initiatePayment(distinct);

        assertThat(res1.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(res2.providerReference()).isEqualTo(res1.providerReference());
        assertThat(res3.providerReference()).isNotEqualTo(res1.providerReference());
    }

    @Test
    @DisplayName("Refund validation: Should fail invalid refunds and succeed valid requests")
    void shouldReturnFailureForInvalidRefundRequests() {
        RefundResult invalidAmount = provider.initiateRefund(
                new RefundRequest(UUID.randomUUID(), "PAY-MOCK-1234", BigDecimal.ZERO, "USD", "Zero amount"));
        assertThat(invalidAmount.success()).isFalse();
        assertThat(invalidAmount.errorMessage()).contains("positive amount");

        RefundResult blankRef = provider.initiateRefund(
                new RefundRequest(UUID.randomUUID(), " ", BigDecimal.TEN, "USD", "Missing ref"));
        assertThat(blankRef.success()).isFalse();
        assertThat(blankRef.errorMessage()).contains("provider payment reference");

        RefundResult valid = provider.initiateRefund(
                new RefundRequest(UUID.randomUUID(), "PAY-MOCK-1234", BigDecimal.TEN, "USD", "Defective item"));
        assertThat(valid.success()).isTrue();
        assertThat(valid.providerRefundId()).startsWith("REF-MOCK-");
    }
}
