package com.operationspilot.returns;

import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderItem;
import com.operationspilot.order.domain.OrderStatus;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.outbox.service.OutboxService;
import com.operationspilot.payment.domain.Payment;
import com.operationspilot.payment.domain.PaymentStatus;
import com.operationspilot.payment.provider.PaymentProvider;
import com.operationspilot.payment.provider.RefundResult;
import com.operationspilot.payment.repository.PaymentRepository;
import com.operationspilot.returns.domain.Refund;
import com.operationspilot.returns.domain.RestockDecision;
import com.operationspilot.returns.domain.ReturnRequest;
import com.operationspilot.returns.domain.ReturnStatus;
import com.operationspilot.returns.dto.CreateReturnRequest;
import com.operationspilot.returns.dto.IssueRefundRequest;
import com.operationspilot.returns.dto.ReceiveReturnRequest;
import com.operationspilot.returns.dto.RefundResponse;
import com.operationspilot.returns.dto.ReturnDecisionRequest;
import com.operationspilot.returns.repository.RefundRepository;
import com.operationspilot.returns.repository.ReturnRequestRepository;
import com.operationspilot.returns.service.ReturnsAndRefundsService;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.domain.SellerStatus;
import com.operationspilot.seller.repository.SellerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReturnsAndRefundsServiceTest {

    @Mock
    private ReturnRequestRepository returnRepository;

    @Mock
    private RefundRepository refundRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private SellerRepository sellerRepository;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private PaymentProvider paymentProvider;

    @Mock
    private OutboxService outboxService;

    private ReturnsAndRefundsService service;

    private User customer;
    private User sellerUser;
    private Seller seller;
    private Order deliveredOrder;
    private Payment payment;

    @BeforeEach
    void setUp() {
        service = new ReturnsAndRefundsService(returnRepository, refundRepository, orderRepository,
                paymentRepository, sellerRepository, inventoryService, paymentProvider, outboxService);

        customer = new User(UUID.randomUUID(), "buyer@stockflow.com", "hash", "Buyer", Role.CUSTOMER);
        sellerUser = new User(UUID.randomUUID(), "seller@stockflow.com", "hash", "Seller", Role.SELLER);
        seller = new Seller(UUID.randomUUID(), sellerUser, "TechStore", "seller@stockflow.com", SellerStatus.ACTIVE);

        deliveredOrder = new Order(UUID.randomUUID(), "ORD-DELIVERED", customer, BigDecimal.valueOf(100), "USD", "100 St");
        deliveredOrder.transitionTo(OrderStatus.CONFIRMED);
        deliveredOrder.transitionTo(OrderStatus.PROCESSING);
        deliveredOrder.transitionTo(OrderStatus.SHIPPED);
        deliveredOrder.transitionTo(OrderStatus.DELIVERED);

        OrderItem item = new OrderItem(UUID.randomUUID(), deliveredOrder, seller, UUID.randomUUID(), "SKU-TECH", "Gadget",
                BigDecimal.valueOf(100), 1, BigDecimal.ZERO, "USD");
        deliveredOrder.addItem(item);

        payment = new Payment(UUID.randomUUID(), deliveredOrder, "MOCK", BigDecimal.valueOf(100), "USD");
        payment.markSucceeded("REF-123");
    }

    @Test
    @DisplayName("Should reject return request if order is not DELIVERED")
    void shouldRejectReturnForUndeliveredOrder() {
        Order pendingOrder = new Order(UUID.randomUUID(), "ORD-PEND", customer, BigDecimal.TEN, "USD", "Addr");
        when(orderRepository.findById(pendingOrder.getId())).thenReturn(Optional.of(pendingOrder));

        CreateReturnRequest request = new CreateReturnRequest(pendingOrder.getId(), "Defective item");

        assertThatThrownBy(() -> service.requestReturn(request, customer))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Returns can only be requested for DELIVERED orders");
    }

    @Test
    @DisplayName("Multi-seller orders create independent seller-scoped returns")
    void multiSellerReturnsAreScopedToSelectedSeller() {
        User secondSellerUser = new User(UUID.randomUUID(), "second@stockflow.com", "hash", "Second", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondSellerUser, "SecondStore", "second@stockflow.com", SellerStatus.ACTIVE);
        deliveredOrder.addItem(new OrderItem(UUID.randomUUID(), deliveredOrder, secondSeller, UUID.randomUUID(), "SKU-SECOND", "Second item",
                BigDecimal.TEN, 1, BigDecimal.ZERO, "USD"));
        when(orderRepository.findByIdWithLock(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByOrderId(deliveredOrder.getId())).thenReturn(List.of(), List.of());
        when(returnRepository.save(any(ReturnRequest.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var first = service.requestReturn(new CreateReturnRequest(deliveredOrder.getId(), "Damaged one", seller.getId()), customer);
        var second = service.requestReturn(new CreateReturnRequest(deliveredOrder.getId(), "Damaged two", secondSeller.getId()), customer);

        assertThat(first.sellerId()).isEqualTo(seller.getId());
        assertThat(first.sellerSubtotal()).isEqualByComparingTo("100.00");
        assertThat(first.multiSellerOrder()).isTrue();
        assertThat(second.sellerId()).isEqualTo(secondSeller.getId());
        assertThat(second.sellerSubtotal()).isEqualByComparingTo("10.00");
        verify(outboxService, times(2)).publishEvent(eq("RETURN_REQUESTED"), eq("ReturnRequest"), any(), any());
    }

    @Test
    @DisplayName("Multi-seller return request requires an explicit store selection")
    void multiSellerReturnRequiresSellerSelection() {
        User secondSellerUser = new User(UUID.randomUUID(), "second@stockflow.com", "hash", "Second", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondSellerUser, "SecondStore", "second@stockflow.com", SellerStatus.ACTIVE);
        deliveredOrder.addItem(new OrderItem(UUID.randomUUID(), deliveredOrder, secondSeller, UUID.randomUUID(), "SKU-SECOND", "Second item",
                BigDecimal.TEN, 1, BigDecimal.ZERO, "USD"));
        when(orderRepository.findByIdWithLock(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));

        assertThatThrownBy(() -> service.requestReturn(new CreateReturnRequest(deliveredOrder.getId(), "Damaged"), customer))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Select which seller");
        verifyNoInteractions(outboxService);
    }

    @Test
    @DisplayName("Restock Policy: RESTOCK decision triggers inventory restock; SCRAP does not")
    void shouldFollowRestockDecisionPolicy() {
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Defect");
        returnReq.approve();

        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));

        // 1. Receive with RESTOCK
        ReceiveReturnRequest restockRequest = new ReceiveReturnRequest(RestockDecision.RESTOCK);
        service.receiveReturn(returnReq.getId(), restockRequest, sellerUser);
        verify(inventoryService).restockReturnedInventory(eq("SKU-TECH"), eq(1), eq(returnReq.getId().toString()), eq(sellerUser.getEmail()));

        // 2. Receive with SCRAP: inventoryService must NOT be called again
        clearInvocations(inventoryService);
        returnReq.approve();
        ReceiveReturnRequest scrapRequest = new ReceiveReturnRequest(RestockDecision.SCRAP);
        service.receiveReturn(returnReq.getId(), scrapRequest, sellerUser);
        verifyNoInteractions(inventoryService);
    }

    @Test
    @DisplayName("Financial Invariant: Refund amount cannot exceed remaining refundable balance")
    void shouldRejectRefundExceedingOrderBalance() {
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Return");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);
        when(orderRepository.findById(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(paymentRepository.findByOrderId(deliveredOrder.getId())).thenReturn(List.of(payment));
        when(refundRepository.calculateTotalRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.valueOf(80)); // 80 already refunded
        when(refundRepository.calculateUnallocatedRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);

        // Attempting to refund $30 when only $20 remains on a $100 order!
        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(30), "Overcharge", returnReq.getId());

        assertThatThrownBy(() -> service.issueRefund(request, sellerUser, false))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("exceeds remaining refundable balance");
    }

    @Test
    @DisplayName("Should successfully issue refund within refundable balance")
    void shouldIssueRefundWithinBalance() {
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Return");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);
        when(orderRepository.findById(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(paymentRepository.findByOrderId(deliveredOrder.getId())).thenReturn(List.of(payment));
        when(refundRepository.calculateTotalRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateUnallocatedRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateTotalRefundedAmountForReturn(returnReq.getId())).thenReturn(BigDecimal.ZERO);
        when(paymentProvider.initiateRefund(any())).thenReturn(RefundResult.success("REFUND-EXT-1"));
        when(refundRepository.save(any(Refund.class))).thenAnswer(i -> i.getArgument(0));

        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(50), "Goodwill", returnReq.getId());
        RefundResponse response = service.issueRefund(request, sellerUser, false);

        assertThat(response.amount()).isEqualByComparingTo("50.00");
        assertThat(response.returnRequestId()).isEqualTo(returnReq.getId());
        assertThat(response.providerRefundId()).isEqualTo("REFUND-EXT-1");
        verify(outboxService).publishEvent(eq("REFUND_COMPLETED"), eq("Refund"), any(), any());
    }

    @Test
    @DisplayName("BOLA Defense: Should reject refund attempt by another seller")
    void shouldRejectUnauthorizedSellerIssuingRefund() {
        User otherSellerUser = new User(UUID.randomUUID(), "other@stockflow.com", "hash", "Other Seller", Role.SELLER);
        Seller otherSeller = new Seller(UUID.randomUUID(), otherSellerUser, "OtherStore", "other@stockflow.com", SellerStatus.ACTIVE);

        when(orderRepository.findById(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Return");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(sellerRepository.findByUserId(otherSellerUser.getId())).thenReturn(Optional.of(otherSeller));

        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(25), "Unauthorized", returnReq.getId());

        assertThatThrownBy(() -> service.issueRefund(request, otherSellerUser, false))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("another seller's order");
        verifyNoInteractions(paymentProvider);
    }

    @Test
    @DisplayName("Seller cannot issue an order-wide refund on a multi-seller order")
    void sellerRefundIsRejectedForMultiSellerOrder() {
        User secondUser = new User(UUID.randomUUID(), "second@stockflow.com", "hash", "Second", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondUser, "SecondStore", "second@stockflow.com", SellerStatus.ACTIVE);
        deliveredOrder.addItem(new OrderItem(UUID.randomUUID(), deliveredOrder, secondSeller, UUID.randomUUID(), "SKU-2", "Second item",
                BigDecimal.TEN, 1, BigDecimal.ZERO, "USD"));
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Return");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);
        when(orderRepository.findByIdWithLock(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));

        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(10), "Refund", returnReq.getId());
        assertThatThrownBy(() -> service.issueRefund(request, sellerUser, false))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("multi-seller orders");
        verifyNoInteractions(paymentProvider);
    }

    @Test
    @DisplayName("Admin refund cannot exceed the selected seller's return subtotal")
    void adminRefundIsCappedAtSellerReturnSubtotal() {
        User secondUser = new User(UUID.randomUUID(), "second@stockflow.com", "hash", "Second", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondUser, "SecondStore", "second@stockflow.com", SellerStatus.ACTIVE);
        deliveredOrder.addItem(new OrderItem(UUID.randomUUID(), deliveredOrder, secondSeller, UUID.randomUUID(), "SKU-2", "Second item",
                BigDecimal.TEN, 1, BigDecimal.ZERO, "USD"));
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, secondSeller, "Return second seller item");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);
        User admin = new User(UUID.randomUUID(), "admin@stockflow.com", "hash", "Admin", Role.ADMIN);

        when(orderRepository.findByIdWithLock(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(paymentRepository.findByOrderId(deliveredOrder.getId())).thenReturn(List.of(payment));
        when(refundRepository.calculateTotalRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateUnallocatedRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateTotalRefundedAmountForReturn(returnReq.getId())).thenReturn(BigDecimal.ZERO);

        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(11), "Over seller subtotal", returnReq.getId());
        assertThatThrownBy(() -> service.issueRefund(request, admin, true))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("exceeds the remaining refundable amount for this return");
        verifyNoInteractions(paymentProvider);
    }

    @Test
    @DisplayName("Full refund by admin transitions payment to REFUNDED and completes RECEIVED returns")
    void shouldMarkPaymentRefundedAndCompleteReturnOnFullRefund() {
        User admin = new User(UUID.randomUUID(), "admin@stockflow.com", "hash", "Admin", Role.ADMIN);
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Defective");
        returnReq.approve();
        returnReq.receive(RestockDecision.RESTOCK);

        when(orderRepository.findById(deliveredOrder.getId())).thenReturn(Optional.of(deliveredOrder));
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));
        when(paymentRepository.findByOrderId(deliveredOrder.getId())).thenReturn(List.of(payment));
        when(refundRepository.calculateTotalRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateUnallocatedRefundedAmount(deliveredOrder.getId())).thenReturn(BigDecimal.ZERO);
        when(refundRepository.calculateTotalRefundedAmountForReturn(returnReq.getId())).thenReturn(BigDecimal.ZERO);
        when(paymentProvider.initiateRefund(any())).thenReturn(RefundResult.success("REFUND-FULL-1"));
        when(refundRepository.save(any(Refund.class))).thenAnswer(i -> i.getArgument(0));

        IssueRefundRequest request = new IssueRefundRequest(deliveredOrder.getId(), BigDecimal.valueOf(100), "Full refund", returnReq.getId());
        RefundResponse response = service.issueRefund(request, admin, true);

        assertThat(response.amount()).isEqualByComparingTo("100.00");
        assertThat(deliveredOrder.getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(returnReq.getStatus()).isEqualTo(ReturnStatus.COMPLETED);
        verify(paymentRepository).save(payment);
        verify(returnRepository).save(returnReq);
    }

    @Test
    @DisplayName("Should persist and propagate seller comments in RETURN_DECIDED outbox event")
    void shouldIncludeCommentsInDecideReturnOutboxEvent() {
        ReturnRequest returnReq = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Broken");
        when(returnRepository.findByIdForUpdate(returnReq.getId())).thenReturn(Optional.of(returnReq));

        var response = service.decideReturn(returnReq.getId(), new ReturnDecisionRequest(true, "Approved defect claim"), sellerUser);

        assertThat(response.status()).isEqualTo(ReturnStatus.APPROVED);
        verify(outboxService).publishEvent(
                eq("RETURN_DECIDED"),
                eq("ReturnRequest"),
                eq(returnReq.getId().toString()),
                argThat(payload -> payload instanceof java.util.Map<?, ?> m
                        && "Approved defect claim".equals(m.get("comments"))
                        && Boolean.TRUE.equals(m.get("approved")))
        );
    }

    @Test
    @DisplayName("Should retrieve returns submitted by customer and store-level returns for seller")
    void shouldRetrieveCustomerAndSellerReturns() {
        ReturnRequest ret = new ReturnRequest(UUID.randomUUID(), deliveredOrder, customer, seller, "Damaged item");

        when(returnRepository.findByCustomerId(customer.getId())).thenReturn(List.of(ret));
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(returnRepository.findBySellerId(seller.getId())).thenReturn(List.of(ret));

        assertThat(service.getCustomerReturns(customer)).hasSize(1);
        assertThat(service.getSellerReturns(sellerUser)).hasSize(1);
    }
}
