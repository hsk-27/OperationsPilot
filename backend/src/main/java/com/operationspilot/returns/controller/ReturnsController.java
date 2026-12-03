package com.operationspilot.returns.controller;

import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.security.UserPrincipal;
import com.operationspilot.returns.dto.*;
import com.operationspilot.returns.service.ReturnsAndRefundsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/returns")
@Tag(name = "Returns & Refunds", description = "Return Processing, Restock Decisions, and Refund Management")
public class ReturnsController {

    private final ReturnsAndRefundsService service;

    public ReturnsController(ReturnsAndRefundsService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Customer: View all return requests submitted by current customer")
    public ResponseEntity<List<ReturnResponse>> getCustomerReturns(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(service.getCustomerReturns(principal.getUser()));
    }

    @GetMapping("/seller")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Seller: View all return requests assigned to seller's store")
    public ResponseEntity<List<ReturnResponse>> getSellerReturns(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(service.getSellerReturns(principal.getUser()));
    }

    @GetMapping("/orders/{orderId}")
    @Operation(summary = "View return requests for a specific order (requires ownership)")
    public ResponseEntity<List<ReturnResponse>> getOrderReturns(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(service.getOrderReturns(orderId, principal.getUser()));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Customer: Request return for a delivered order")
    public ResponseEntity<ReturnResponse> requestReturn(
            @Valid @RequestBody CreateReturnRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.requestReturn(request, principal.getUser()));
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Seller: Approve or reject return request")
    public ResponseEntity<ReturnResponse> decideReturn(
            @PathVariable UUID id,
            @Valid @RequestBody ReturnDecisionRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(service.decideReturn(id, request, principal.getUser()));
    }

    @PostMapping("/{id}/receive")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Seller: Receive item and execute restock policy (RESTOCK, QUARANTINE, SCRAP)")
    public ResponseEntity<ReturnResponse> receiveReturn(
            @PathVariable UUID id,
            @Valid @RequestBody ReceiveReturnRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(service.receiveReturn(id, request, principal.getUser()));
    }

    @PostMapping("/refunds")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Issue refund (validates remaining refundable balance)")
    public ResponseEntity<RefundResponse> issueRefund(
            @Valid @RequestBody IssueRefundRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        boolean isAdmin = principal.getRole() == Role.ADMIN || principal.getRole() == Role.OWNER;
        return ResponseEntity.status(HttpStatus.CREATED).body(service.issueRefund(request, principal.getUser(), isAdmin));
    }
}
