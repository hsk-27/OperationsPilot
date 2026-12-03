package com.operationspilot.catalog.dto;

import com.operationspilot.catalog.domain.Product;
import com.operationspilot.inventory.domain.Inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ProductResponse(
        UUID id,
        UUID sellerId,
        String storeName,
        UUID categoryId,
        String categoryName,
        String sku,
        int availableQuantity,
        String title,
        String description,
        BigDecimal price,
        String currency,
        boolean active,
        Instant createdAt,
        Instant updatedAt
) {
    public static ProductResponse from(Product product, Inventory inventory) {
        return new ProductResponse(
                product.getId(),
                product.getSeller().getId(),
                product.getSeller().getStoreName(),
                product.getCategory() != null ? product.getCategory().getId() : null,
                product.getCategory() != null ? product.getCategory().getName() : null,
                inventory != null ? inventory.getSku() : null,
                inventory != null ? inventory.getAvailableQuantity() : 0,
                product.getTitle(),
                product.getDescription(),
                product.getPrice(),
                product.getCurrency(),
                product.isActive(),
                product.getCreatedAt(),
                product.getUpdatedAt()
        );
    }
}
