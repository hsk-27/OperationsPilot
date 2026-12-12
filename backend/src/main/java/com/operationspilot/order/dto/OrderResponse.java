package com.operationspilot.order.dto;

import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Objects;

public record OrderResponse(
        UUID id,
        String orderNumber,
        UUID customerId,
        OrderStatus status,
        BigDecimal totalAmount,
        String currency,
        String shippingAddress,
        List<OrderItemResponse> items,
        Instant createdAt,
        Instant updatedAt
) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCustomer().getId(),
                order.getStatus(),
                order.getTotalAmount(),
                order.getCurrency(),
                order.getShippingAddress(),
                order.getItems().stream().map(OrderItemResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }

    public static OrderResponse forSeller(Order order, UUID sellerId) {
        List<OrderItemResponse> sellerItems = order.getItems().stream()
                .filter(item -> Objects.equals(item.getSeller().getId(), sellerId))
                .map(OrderItemResponse::from)
                .toList();
        BigDecimal sellerSubtotal = order.getItems().stream()
                .filter(item -> Objects.equals(item.getSeller().getId(), sellerId))
                .map(item -> item.getSubtotal() != null ? item.getSubtotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new OrderResponse(order.getId(), order.getOrderNumber(), order.getCustomer().getId(), order.getStatus(),
                sellerSubtotal, order.getCurrency(), order.getShippingAddress(), sellerItems,
                order.getCreatedAt(), order.getUpdatedAt());
    }
}
