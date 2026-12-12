package com.operationspilot.returns.dto;

import com.operationspilot.returns.domain.RestockDecision;
import com.operationspilot.returns.domain.ReturnRequest;
import com.operationspilot.returns.domain.ReturnStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ReturnResponse(
        UUID id,
        UUID orderId,
        UUID customerId,
        UUID sellerId,
        String storeName,
        BigDecimal sellerSubtotal,
        boolean multiSellerOrder,
        String reason,
        ReturnStatus status,
        RestockDecision restockDecision,
        Instant createdAt,
        Instant updatedAt
) {
    public static ReturnResponse from(ReturnRequest req) {
        BigDecimal sellerSubtotal = req.getOrder().getItems().stream()
                .filter(item -> item.getSeller().getId().equals(req.getSeller().getId()))
                .map(item -> item.getSubtotal() != null ? item.getSubtotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean multiSellerOrder = req.getOrder().getItems().stream()
                .map(item -> item.getSeller().getId())
                .distinct()
                .count() > 1;
        return new ReturnResponse(
                req.getId(),
                req.getOrder().getId(),
                req.getCustomer().getId(),
                req.getSeller().getId(),
                req.getSeller().getStoreName(),
                sellerSubtotal,
                multiSellerOrder,
                req.getReason(),
                req.getStatus(),
                req.getRestockDecision(),
                req.getCreatedAt(),
                req.getUpdatedAt()
        );
    }
}
