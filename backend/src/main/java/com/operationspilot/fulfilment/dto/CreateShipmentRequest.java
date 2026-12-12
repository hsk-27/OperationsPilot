package com.operationspilot.fulfilment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateShipmentRequest(
        @NotNull(message = "Order ID is required")
        UUID orderId,

        UUID sellerId,

        @NotBlank(message = "Carrier name is required")
        String carrier,

        @NotBlank(message = "Tracking number is required")
        String trackingNumber
) {
    public CreateShipmentRequest(UUID orderId, String carrier, String trackingNumber) {
        this(orderId, null, carrier, trackingNumber);
    }
}
