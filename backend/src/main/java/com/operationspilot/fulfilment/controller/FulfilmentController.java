package com.operationspilot.fulfilment.controller;

import com.operationspilot.fulfilment.dto.CreateShipmentRequest;
import com.operationspilot.fulfilment.dto.ShipmentResponse;
import com.operationspilot.fulfilment.service.FulfilmentService;
import com.operationspilot.identity.security.UserPrincipal;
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
@RequestMapping("/api/v1/fulfilment")
@Tag(name = "Fulfilment", description = "Seller Order Fulfilment & Carrier Tracking")
public class FulfilmentController {

    private final FulfilmentService fulfilmentService;

    public FulfilmentController(FulfilmentService fulfilmentService) {
        this.fulfilmentService = fulfilmentService;
    }

    @PostMapping("/shipments")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Seller: Dispatch shipment and provide tracking number for confirmed order")
    public ResponseEntity<ShipmentResponse> createShipment(
            @Valid @RequestBody CreateShipmentRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fulfilmentService.createShipment(request, principal.getUser()));
    }

    @PostMapping("/shipments/{id}/delivered")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Confirm package delivery by carrier")
    public ResponseEntity<ShipmentResponse> confirmDelivery(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(fulfilmentService.confirmDelivery(id, principal.getUser()));
    }

    @GetMapping("/orders/{orderId}/shipments")
    @Operation(summary = "Get all shipments and tracking numbers for an order (enforces ownership)")
    public ResponseEntity<List<ShipmentResponse>> getOrderShipments(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(fulfilmentService.getShipmentsForOrder(orderId, principal.getUser()));
    }

    @GetMapping("/seller")
    @PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
    @Operation(summary = "Seller: Get all shipments dispatched by current seller")
    public ResponseEntity<List<ShipmentResponse>> getSellerShipments(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(fulfilmentService.getSellerShipments(principal.getUser()));
    }
}
