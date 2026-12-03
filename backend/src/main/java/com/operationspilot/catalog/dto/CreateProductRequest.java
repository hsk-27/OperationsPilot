package com.operationspilot.catalog.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateProductRequest(
        @NotBlank(message = "Title is required")
        String title,

        String description,

        @NotNull(message = "Price is required")
        @DecimalMin(value = "0.01", message = "Price must be greater than zero")
        BigDecimal price,

        String currency,

        UUID categoryId,

        @NotBlank(message = "Initial SKU is required")
        String initialSku,

        @NotNull(message = "Initial stock quantity is required")
        Integer initialStock
) {}
