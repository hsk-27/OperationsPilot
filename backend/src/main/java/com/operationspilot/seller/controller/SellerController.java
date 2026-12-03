package com.operationspilot.seller.controller;

import com.operationspilot.common.domain.PageResponse;
import com.operationspilot.identity.security.UserPrincipal;
import com.operationspilot.inventory.dto.InventoryResponse;
import com.operationspilot.order.dto.OrderItemResponse;
import com.operationspilot.seller.dto.SellerProfileResponse;
import com.operationspilot.seller.dto.UpdateSellerProfileRequest;
import com.operationspilot.seller.service.SellerService;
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
@RequestMapping("/api/v1/seller")
@PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
@Tag(name = "Seller Profile & Inventory", description = "Seller Account, Inventory, and Order Items")
public class SellerController {

    private final SellerService sellerService;

    public SellerController(SellerService sellerService) {
        this.sellerService = sellerService;
    }

    @GetMapping("/profile")
    @Operation(summary = "Get authenticated seller's store profile")
    public ResponseEntity<SellerProfileResponse> getProfile(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(sellerService.getProfile(principal.getUser()));
    }

    @PutMapping("/profile")
    @Operation(summary = "Update store name and business email")
    public ResponseEntity<SellerProfileResponse> updateProfile(
            @Valid @RequestBody UpdateSellerProfileRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(sellerService.updateProfile(request, principal.getUser()));
    }

    @GetMapping("/inventory")
    @Operation(summary = "Get list of all inventory items belonging to authenticated seller")
    public ResponseEntity<PageResponse<InventoryResponse>> getInventory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserPrincipal principal) {
        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return ResponseEntity.ok(PageResponse.from(sellerService.getSellerInventory(principal.getUser(), pageRequest)));
    }

    @GetMapping("/order-items")
    @Operation(summary = "Get all order items sold by this seller")
    public ResponseEntity<List<OrderItemResponse>> getOrderItems(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(sellerService.getSellerOrderItems(principal.getUser()));
    }
}
