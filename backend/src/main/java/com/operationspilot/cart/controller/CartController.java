package com.operationspilot.cart.controller;

import com.operationspilot.cart.dto.AddToCartRequest;
import com.operationspilot.cart.dto.CartResponse;
import com.operationspilot.cart.dto.UpdateCartItemRequest;
import com.operationspilot.cart.service.CartService;
import com.operationspilot.identity.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/cart")
@Tag(name = "Cart", description = "Customer Cart Management Endpoints")
public class CartController {

    private final CartService cartService;

    public CartController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping
    @Operation(summary = "Get the current authenticated customer's cart")
    public ResponseEntity<CartResponse> getCart(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(cartService.getCart(principal.getUser()));
    }

    @PostMapping("/items")
    @Operation(summary = "Add an item to the current cart")
    public ResponseEntity<CartResponse> addItem(
            @Valid @RequestBody AddToCartRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(cartService.addItem(request, principal.getUser()));
    }

    @PutMapping("/items/{sku}")
    @Operation(summary = "Update quantity of a specific item in the cart")
    public ResponseEntity<CartResponse> updateItem(
            @PathVariable String sku,
            @Valid @RequestBody UpdateCartItemRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(cartService.updateItemQuantity(sku, request, principal.getUser()));
    }

    @DeleteMapping("/items/{sku}")
    @Operation(summary = "Remove an item from the cart")
    public ResponseEntity<CartResponse> removeItem(
            @PathVariable String sku,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(cartService.removeItem(sku, principal.getUser()));
    }

    @DeleteMapping
    @Operation(summary = "Clear all items from the current customer's cart")
    public ResponseEntity<CartResponse> clearCart(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(cartService.clearCart(principal.getUser()));
    }
}
