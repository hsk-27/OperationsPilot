package com.operationspilot.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderItem;
import com.operationspilot.order.dto.CancelOrderRequest;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.order.service.OrderService;
import com.operationspilot.payment.domain.Payment;
import com.operationspilot.payment.domain.PaymentStatus;
import com.operationspilot.payment.repository.PaymentRepository;
import com.operationspilot.outbox.service.OutboxService;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.domain.SellerStatus;
import com.operationspilot.cart.repository.CartItemRepository;
import com.operationspilot.cart.repository.CartRepository;
import com.operationspilot.catalog.repository.ProductRepository;
import com.operationspilot.order.service.IdempotencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private CartRepository cartRepository;
    @Mock private CartItemRepository cartItemRepository;
    @Mock private ProductRepository productRepository;
    @Mock private InventoryService inventoryService;
    @Mock private OutboxService outboxService;

    private OrderService orderService;
    private User customer;
    private Order pendingOrder;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(orderRepository, paymentRepository, cartRepository, cartItemRepository,
                productRepository, inventoryService, outboxService, mock(IdempotencyService.class), new ObjectMapper(), 15);
        customer = new User(UUID.randomUUID(), "buyer@example.com", "hash", "Buyer", Role.CUSTOMER);
        pendingOrder = new Order(UUID.randomUUID(), "ORD-PENDING", customer, BigDecimal.valueOf(100), "USD", "1 Main Street");
    }

    @Test
    @DisplayName("Pending or uncertain payment prevents order cancellation")
    void refusesCancellationWhilePaymentIsActiveOrUncertain() {
        for (PaymentStatus status : List.of(PaymentStatus.PENDING, PaymentStatus.UNCERTAIN)) {
            Payment payment = new Payment(UUID.randomUUID(), pendingOrder, "MOCK", pendingOrder.getTotalAmount(), "USD");
            if (status == PaymentStatus.UNCERTAIN) payment.markUncertain("Gateway response is unknown");
            when(orderRepository.findByIdWithLock(pendingOrder.getId())).thenReturn(Optional.of(pendingOrder));
            when(paymentRepository.findByOrderId(pendingOrder.getId())).thenReturn(List.of(payment));

            assertThatThrownBy(() -> orderService.cancelOrder(pendingOrder.getId(),
                    new CancelOrderRequest("Customer request"), customer, false))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .hasMessageContaining("payment is pending or awaiting reconciliation");
            assertThat(pendingOrder.getStatus().name()).isEqualTo("PENDING_PAYMENT");
            verify(inventoryService, never()).releaseReservation(any(), any());
        }
    }

    @Test
    @DisplayName("Seller order response contains only that seller's items and subtotal")
    void sellerOrdersAreReducedToSellerOwnedLines() {
        User ownSellerUser = new User(UUID.randomUUID(), "seller1@example.com", "hash", "Seller One", Role.SELLER);
        User otherSellerUser = new User(UUID.randomUUID(), "seller2@example.com", "hash", "Seller Two", Role.SELLER);
        Seller ownSeller = new Seller(UUID.randomUUID(), ownSellerUser, "One Store", "seller1@example.com", SellerStatus.ACTIVE);
        Seller otherSeller = new Seller(UUID.randomUUID(), otherSellerUser, "Two Store", "seller2@example.com", SellerStatus.ACTIVE);
        Order order = new Order(UUID.randomUUID(), "ORD-MULTI", customer, new BigDecimal("500.00"), "USD", "1 Main Street");
        order.addItem(new OrderItem(UUID.randomUUID(), order, ownSeller, UUID.randomUUID(), "SKU-1", "Own item",
                new BigDecimal("100.00"), 1, BigDecimal.ZERO, "USD"));
        order.addItem(new OrderItem(UUID.randomUUID(), order, otherSeller, UUID.randomUUID(), "SKU-2", "Other item",
                new BigDecimal("400.00"), 1, BigDecimal.ZERO, "USD"));
        when(orderRepository.findOrdersContainingSeller(eq(ownSeller.getId()), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(order)));

        var sellerOrders = orderService.getSellerOrders(ownSeller.getId(), PageRequest.of(0, 10));

        assertThat(sellerOrders.getContent()).hasSize(1);
        assertThat(sellerOrders.getContent().getFirst().items()).hasSize(1);
        assertThat(sellerOrders.getContent().getFirst().items().getFirst().sku()).isEqualTo("SKU-1");
        assertThat(sellerOrders.getContent().getFirst().totalAmount()).isEqualByComparingTo("100.00");
    }
}
