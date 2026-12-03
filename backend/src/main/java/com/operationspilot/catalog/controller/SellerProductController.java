package com.operationspilot.catalog.controller;

import com.operationspilot.catalog.dto.CreateProductRequest;
import com.operationspilot.catalog.dto.ProductResponse;
import com.operationspilot.catalog.dto.UpdateProductRequest;
import com.operationspilot.catalog.service.CatalogService;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/seller/products")
@PreAuthorize("hasAnyRole('SELLER', 'ADMIN', 'OWNER')")
@Tag(name = "Seller Products", description = "Seller Product Management Endpoints")
public class SellerProductController {

    private final CatalogService catalogService;

    public SellerProductController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @PostMapping
    @Operation(summary = "Seller: Create a new product listing with initial stock")
    public ResponseEntity<ProductResponse> createProduct(
            @Valid @RequestBody CreateProductRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(catalogService.createProduct(request, principal.getId()));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Seller: Update product details (requires ownership)")
    public ResponseEntity<ProductResponse> updateProduct(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateProductRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        boolean isAdmin = principal.getRole() == Role.ADMIN || principal.getRole() == Role.OWNER;
        return ResponseEntity.ok(catalogService.updateProduct(id, request, principal.getId(), isAdmin));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Seller: Deactivate a product listing (requires ownership)")
    public ResponseEntity<Void> deactivateProduct(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserPrincipal principal) {
        boolean isAdmin = principal.getRole() == Role.ADMIN || principal.getRole() == Role.OWNER;
        catalogService.deactivateProduct(id, principal.getId(), isAdmin);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/activate")
    @Operation(summary = "Seller: Activate a deactivated product listing (requires ownership)")
    public ResponseEntity<ProductResponse> activateProduct(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserPrincipal principal) {
        boolean isAdmin = principal.getRole() == Role.ADMIN || principal.getRole() == Role.OWNER;
        return ResponseEntity.ok(catalogService.activateProduct(id, principal.getId(), isAdmin));
    }
}
