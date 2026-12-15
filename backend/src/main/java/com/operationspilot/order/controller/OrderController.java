package com.operationspilot.order.controller;

import com.operationspilot.common.domain.PageResponse;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.security.UserPrincipal;
import com.operationspilot.order.dto.CancelOrderRequest;
import com.operationspilot.order.dto.CheckoutRequest;
import com.operationspilot.order.dto.OrderResponse;
import com.operationspilot.order.service.OrderService;
import com.operationspilot.seller.repository.SellerRepository;
import com.operationspilot.common.exception.ResourceNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders", description = "Order Checkout & Lifecycle Orchestration Endpoints")
public class OrderController {

    private final OrderService orderService;
    private final SellerRepository sellerRepository;

    public OrderController(OrderService orderService, SellerRepository sellerRepository) {
        this.orderService = orderService;
        this.sellerRepository = sellerRepository;
    }

    @PostMapping("/checkout")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Execute idempotent checkout and atomic inventory reservation")
    public ResponseEntity<OrderResponse> checkout(
            @Valid @RequestBody CheckoutRequest request,
            @Parameter(description = "Client-supplied unique idempotency key")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal principal) {

        OrderResponse response = orderService.checkout(request, idempotencyKey, principal.getUser());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @Operation(summary = "Get current customer's order history")
    public ResponseEntity<PageResponse<OrderResponse>> getOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal UserPrincipal principal) {

        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.min(50, Math.max(1, size)));
        return ResponseEntity.ok(PageResponse.from(orderService.getCustomerOrders(principal.getUser(), pageRequest)));
    }

    @GetMapping("/manage")
    @PreAuthorize("hasAnyRole('ADMIN', 'OWNER', 'SELLER', 'OPERATOR')")
    @Operation(summary = "Operations & Seller: List all platform orders for fulfilment and monitoring")
    public ResponseEntity<PageResponse<OrderResponse>> getManageableOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserPrincipal principal) {

        PageRequest pageRequest = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        if (principal.getRole() == Role.SELLER) {
            var seller = sellerRepository.findByUserId(principal.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Seller profile not found for user: " + principal.getId()));
            return ResponseEntity.ok(PageResponse.from(orderService.getSellerOrders(seller.getId(), pageRequest)));
        }
        if (principal.getRole() == Role.OWNER || principal.getRole() == Role.OPERATOR) {
            UUID orgId = com.operationspilot.common.tenant.TenantContext.requireCurrentTenant();
            return ResponseEntity.ok(PageResponse.from(orderService.getOrganizationOrders(orgId, pageRequest)));
        }
        return ResponseEntity.ok(PageResponse.from(orderService.getAllOrders(pageRequest)));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get order details by ID (enforces ownership)")
    public ResponseEntity<OrderResponse> getOrderById(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserPrincipal principal) {
        UUID sellerId = null;
        if (principal.getRole() == Role.SELLER) {
            sellerId = sellerRepository.findByUserId(principal.getId())
                    .map(com.operationspilot.seller.domain.Seller::getId)
                    .orElse(null);
        }
        UUID orgId = (principal.getRole() == Role.OWNER || principal.getRole() == Role.OPERATOR)
                ? com.operationspilot.common.tenant.TenantContext.requireCurrentTenant()
                : com.operationspilot.common.tenant.TenantContext.getCurrentTenant();
        return ResponseEntity.ok(orderService.getOrderById(id, principal.getUser(), sellerId, orgId));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel order and release reserved stock")
    public ResponseEntity<OrderResponse> cancelOrder(
            @PathVariable UUID id,
            @Valid @RequestBody CancelOrderRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        boolean isAdmin = principal.getRole() == Role.ADMIN;
        return ResponseEntity.ok(orderService.cancelOrder(id, request, principal.getUser(), isAdmin));
    }
}
