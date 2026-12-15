package com.operationspilot.inventory.controller;

import com.operationspilot.common.domain.PageResponse;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.security.UserPrincipal;
import com.operationspilot.inventory.dto.InventoryMovementResponse;
import com.operationspilot.inventory.dto.InventoryResponse;
import com.operationspilot.inventory.dto.StockAdjustmentRequest;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.seller.repository.SellerRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/inventory")
@Tag(name = "Inventory", description = "Stock Management & Audit Endpoints")
public class InventoryController {

    private final InventoryService inventoryService;
    private final SellerRepository sellerRepository;

    public InventoryController(InventoryService inventoryService, SellerRepository sellerRepository) {
        this.inventoryService = inventoryService;
        this.sellerRepository = sellerRepository;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER', 'OPERATOR')")
    @Operation(summary = "List all warehouse SKU inventory records")
    public ResponseEntity<PageResponse<InventoryResponse>> listInventory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserPrincipal principal) {
        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return ResponseEntity.ok(PageResponse.from(
                inventoryService.listInventory(pageRequest, sellerId(principal), organizationScope(principal))));
    }

    @GetMapping("/{sku}")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER', 'OPERATOR')")
    @Operation(summary = "Get inventory levels for a specific SKU")
    public ResponseEntity<InventoryResponse> getInventoryBySku(@PathVariable String sku,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(
                inventoryService.getInventoryBySku(sku, sellerId(principal), organizationScope(principal)));
    }

    @PostMapping("/adjust")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER', 'OPERATOR')")
    @Operation(summary = "Manually adjust stock on hand with reason code audit")
    public ResponseEntity<InventoryResponse> adjustStock(
            @Valid @RequestBody StockAdjustmentRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(inventoryService.adjustStock(
                request, principal.getUsername(), sellerId(principal), organizationScope(principal)));
    }

    @GetMapping("/low-stock")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER', 'OPERATOR')")
    @Operation(summary = "Get items below specified available threshold")
    public ResponseEntity<List<InventoryResponse>> getLowStockReport(
            @RequestParam(defaultValue = "10") int threshold,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(
                inventoryService.getLowStockReport(threshold, sellerId(principal), organizationScope(principal)));
    }

    @GetMapping("/{sku}/movements")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER', 'OPERATOR')")
    @Operation(summary = "Get historical inventory movements and reason codes for SKU")
    public ResponseEntity<PageResponse<InventoryMovementResponse>> getMovements(
            @PathVariable String sku,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserPrincipal principal) {
        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return ResponseEntity.ok(PageResponse.from(
                inventoryService.getMovementHistory(sku, pageRequest, sellerId(principal), organizationScope(principal))));
    }

    private java.util.UUID sellerId(UserPrincipal principal) {
        if (principal.getRole() != Role.SELLER) return null;
        return sellerRepository.findByUserId(principal.getId())
                .map(com.operationspilot.seller.domain.Seller::getId)
                .orElseThrow(() -> new ResourceNotFoundException("Seller profile not found for user: " + principal.getId()));
    }

    private java.util.UUID organizationScope(UserPrincipal principal) {
        if (principal.getRole() == Role.OWNER || principal.getRole() == Role.OPERATOR) {
            return TenantContext.requireCurrentTenant();
        }
        return null;
    }
}
