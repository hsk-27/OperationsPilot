package com.operationspilot.returns.service;

import com.operationspilot.common.domain.Money;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.exception.ResourceNotFoundException;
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
import com.operationspilot.payment.provider.RefundRequest;
import com.operationspilot.payment.provider.RefundResult;
import com.operationspilot.payment.repository.PaymentRepository;
import com.operationspilot.returns.domain.Refund;
import com.operationspilot.returns.domain.RestockDecision;
import com.operationspilot.returns.domain.ReturnRequest;
import com.operationspilot.returns.domain.ReturnStatus;
import com.operationspilot.returns.dto.*;
import com.operationspilot.returns.repository.RefundRepository;
import com.operationspilot.returns.repository.ReturnRequestRepository;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.repository.SellerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ReturnsAndRefundsService {

    private static final Logger log = LoggerFactory.getLogger(ReturnsAndRefundsService.class);

    private final ReturnRequestRepository returnRepository;
    private final RefundRepository refundRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final SellerRepository sellerRepository;
    private final InventoryService inventoryService;
    private final PaymentProvider paymentProvider;
    private final OutboxService outboxService;

    public ReturnsAndRefundsService(ReturnRequestRepository returnRepository,
                                   RefundRepository refundRepository,
                                   OrderRepository orderRepository,
                                   PaymentRepository paymentRepository,
                                   SellerRepository sellerRepository,
                                   InventoryService inventoryService,
                                   PaymentProvider paymentProvider,
                                   OutboxService outboxService) {
        this.returnRepository = returnRepository;
        this.refundRepository = refundRepository;
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.sellerRepository = sellerRepository;
        this.inventoryService = inventoryService;
        this.paymentProvider = paymentProvider;
        this.outboxService = outboxService;
    }

    @Transactional
    public ReturnResponse requestReturn(CreateReturnRequest request, User customer) {
        Order order = orderRepository.findByIdWithLock(request.orderId())
                .or(() -> orderRepository.findById(request.orderId()))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + request.orderId()));

        if (!order.getCustomer().getId().equals(customer.getId())) {
            throw new UnauthorizedException("You are not authorized to request return for this order");
        }

        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw new BusinessRuleViolationException("Returns can only be requested for DELIVERED orders. Current status: " + order.getStatus());
        }

        if (order.getItems() == null || order.getItems().isEmpty()) {
            throw new BusinessRuleViolationException("Order has no items eligible for return");
        }

        Map<UUID, Seller> sellersById = new LinkedHashMap<>();
        for (OrderItem item : order.getItems()) {
            sellersById.putIfAbsent(item.getSeller().getId(), item.getSeller());
        }

        UUID requestedSellerId = request.sellerId();
        if (requestedSellerId == null && sellersById.size() > 1) {
            throw new BusinessRuleViolationException("Select which seller's items this return covers");
        }
        if (requestedSellerId == null) requestedSellerId = sellersById.keySet().iterator().next();
        Seller returnSeller = sellersById.get(requestedSellerId);
        if (returnSeller == null) {
            throw new BusinessRuleViolationException("The selected seller has no items in this order");
        }

        boolean returnAlreadyExists = returnRepository.findByOrderId(order.getId()).stream()
                .filter(existing -> existing.getSeller().getId().equals(returnSeller.getId()))
                .anyMatch(existing -> existing.getStatus() != ReturnStatus.REJECTED);
        if (returnAlreadyExists) {
            throw new BusinessRuleViolationException("A return request already exists for this seller's items in the order");
        }

        ReturnRequest returnReq = new ReturnRequest(
                UUID.randomUUID(),
                order,
                customer,
                returnSeller,
                request.reason().trim()
        );
        returnReq = returnRepository.save(returnReq);

        outboxService.publishEvent(
                "RETURN_REQUESTED",
                "ReturnRequest",
                returnReq.getId().toString(),
                Map.of("returnId", returnReq.getId(), "orderId", order.getId(), "reason", returnReq.getReason())
        );

        log.info("Return requested for order {} by customer {}", order.getOrderNumber(), customer.getEmail());
        return ReturnResponse.from(returnReq);
    }

    @Transactional
    public ReturnResponse decideReturn(UUID returnId, ReturnDecisionRequest request, User sellerUser) {
        ReturnRequest returnReq = returnRepository.findByIdForUpdate(returnId)
                .orElseThrow(() -> new ResourceNotFoundException("Return request not found: " + returnId));

        validateSellerOwnership(returnReq.getSeller(), sellerUser);

        if (returnReq.getStatus() != ReturnStatus.REQUESTED) {
            throw new BusinessRuleViolationException("Cannot decide on return in status " + returnReq.getStatus());
        }

        if (Boolean.TRUE.equals(request.approved())) {
            returnReq.approve();
        } else {
            returnReq.reject();
        }
        returnRepository.save(returnReq);

        String comments = request.comments() != null ? request.comments().trim() : "";
        outboxService.publishEvent(
                "RETURN_DECIDED",
                "ReturnRequest",
                returnReq.getId().toString(),
                Map.of(
                        "returnId", returnReq.getId(),
                        "orderId", returnReq.getOrder().getId(),
                        "approved", Boolean.TRUE.equals(request.approved()),
                        "comments", comments
                )
        );

        log.info("Seller {} decided return {}: approved={}, comments='{}'",
                sellerUser.getEmail(), returnId, request.approved(), comments);
        return ReturnResponse.from(returnReq);
    }

    @Transactional
    public ReturnResponse receiveReturn(UUID returnId, ReceiveReturnRequest request, User sellerUser) {
        ReturnRequest returnReq = returnRepository.findByIdForUpdate(returnId)
                .orElseThrow(() -> new ResourceNotFoundException("Return request not found: " + returnId));

        validateSellerOwnership(returnReq.getSeller(), sellerUser);

        if (returnReq.getStatus() != ReturnStatus.APPROVED) {
            throw new BusinessRuleViolationException("Return must be APPROVED before receipt. Status: " + returnReq.getStatus());
        }

        returnReq.receive(request.restockDecision());
        returnRepository.save(returnReq);

        // Explicit restock policy decision
        if (request.restockDecision() == RestockDecision.RESTOCK) {
            for (OrderItem item : returnReq.getOrder().getItems()) {
                if (item.getSeller().getId().equals(returnReq.getSeller().getId())) {
                    inventoryService.restockReturnedInventory(
                            item.getSku(),
                            item.getQuantity(),
                            returnReq.getId().toString(),
                            sellerUser.getEmail()
                    );
                }
            }
            log.info("Restocked inventory for approved return {}", returnId);
        } else {
            log.info("Return {} items routed to {} (inventory was not restocked to active pool)",
                    returnId, request.restockDecision());
        }

        return ReturnResponse.from(returnReq);
    }

    @Transactional
    public RefundResponse issueRefund(IssueRefundRequest request, User actor, boolean isAdmin) {
        Order order = orderRepository.findByIdWithLock(request.orderId())
                .or(() -> orderRepository.findById(request.orderId()))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + request.orderId()));

        if (request.returnRequestId() == null) {
            throw new BusinessRuleViolationException("Refunds must be associated with a received return request");
        }
        ReturnRequest returnReq = returnRepository.findByIdForUpdate(request.returnRequestId())
                .orElseThrow(() -> new ResourceNotFoundException("Return request not found: " + request.returnRequestId()));
        if (!returnReq.getOrder().getId().equals(order.getId())) {
            throw new BusinessRuleViolationException("Return request does not belong to the specified order");
        }
        if (returnReq.getStatus() != ReturnStatus.RECEIVED) {
            throw new BusinessRuleViolationException("A refund can only be issued for a received return");
        }

        // Enforce seller ownership for non-admin actors (BOLA defense)
        if (!isAdmin) {
            Seller actorSeller = sellerRepository.findByUserId(actor.getId())
                    .orElseThrow(() -> new UnauthorizedException("Seller profile not found for user: " + actor.getId()));
            boolean sellerIsParticipant = order.getItems().stream()
                    .anyMatch(item -> item.getSeller().getId().equals(actorSeller.getId()));
            if (!sellerIsParticipant) {
                throw new UnauthorizedException("You are not authorized to issue a refund for another seller's order");
            }
            long sellerCount = order.getItems().stream()
                    .map(item -> item.getSeller().getId())
                    .distinct()
                    .count();
            if (sellerCount > 1) {
                throw new BusinessRuleViolationException(
                        "Seller-issued refunds are unavailable for multi-seller orders; an administrator must issue the refund");
            }
            if (!returnReq.getSeller().getId().equals(actorSeller.getId())) {
                throw new UnauthorizedException("You are not authorized to refund another seller's return");
            }
        }

        List<Payment> succeededPayments = paymentRepository.findByOrderId(order.getId()).stream()
                .filter(p -> p.getStatus() == PaymentStatus.SUCCEEDED)
                .toList();

        if (succeededPayments.isEmpty()) {
            throw new BusinessRuleViolationException("Cannot refund order without confirmed payment");
        }
        Payment payment = succeededPayments.getFirst();

        BigDecimal unallocatedRefunds = refundRepository.calculateUnallocatedRefundedAmount(order.getId());
        if (unallocatedRefunds.compareTo(BigDecimal.ZERO) > 0) {
            throw new BusinessRuleViolationException(
                    "Existing refunds are not linked to a return and require reconciliation before another refund");
        }

        // Financial invariants: neither the order nor this seller's return can be over-refunded.
        BigDecimal totalRefunded = refundRepository.calculateTotalRefundedAmount(order.getId());
        Money orderTotal = Money.of(order.getTotalAmount(), order.getCurrency());
        Money alreadyRefunded = Money.of(totalRefunded, order.getCurrency());
        Money remainingRefundable = orderTotal.subtract(alreadyRefunded);
        Money requestedRefund = Money.of(request.amount(), order.getCurrency());

        if (requestedRefund.isGreaterThan(remainingRefundable)) {
            throw new BusinessRuleViolationException(
                    "Refund amount (" + request.amount() + ") exceeds remaining refundable balance (" + remainingRefundable.amount() + ")");
        }

        BigDecimal sellerSubtotal = order.getItems().stream()
                .filter(item -> item.getSeller().getId().equals(returnReq.getSeller().getId()))
                .map(item -> item.getSubtotal() != null ? item.getSubtotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal refundedForReturn = refundRepository.calculateTotalRefundedAmountForReturn(returnReq.getId());
        Money remainingForReturn = Money.of(sellerSubtotal, order.getCurrency())
                .subtract(Money.of(refundedForReturn, order.getCurrency()));
        if (requestedRefund.isGreaterThan(remainingForReturn)) {
            throw new BusinessRuleViolationException(
                    "Refund amount (" + request.amount() + ") exceeds the remaining refundable amount for this return ("
                            + remainingForReturn.amount() + ")");
        }

        // Pre-validate order transition before invoking payment gateway refund
        BigDecimal newTotalRefunded = totalRefunded.add(request.amount());
        if (newTotalRefunded.compareTo(order.getTotalAmount()) >= 0
                && !order.getStatus().canTransitionTo(OrderStatus.REFUNDED)) {
            throw new BusinessRuleViolationException(
                    "Order in status " + order.getStatus() + " cannot transition to REFUNDED");
        }

        // Invoke payment gateway refund
        RefundRequest refundReq = new RefundRequest(
                payment.getId(),
                payment.getProviderReference(),
                request.amount(),
                order.getCurrency(),
                request.reason()
        );
        RefundResult refundResult = paymentProvider.initiateRefund(refundReq);

        if (!refundResult.success()) {
            throw new BusinessRuleViolationException("Payment gateway rejected refund: " + refundResult.errorMessage());
        }

        Refund refund = new Refund(
                UUID.randomUUID(),
                order,
                payment,
                returnReq,
                request.amount(),
                order.getCurrency(),
                request.reason().trim(),
                refundResult.providerRefundId()
        );
        refund = refundRepository.save(refund);

        BigDecimal newReturnRefunded = refundedForReturn.add(request.amount());
        if (newReturnRefunded.compareTo(sellerSubtotal) >= 0) {
            returnReq.complete();
            returnRepository.save(returnReq);
        }

        // Transition the order only when every order-level refundable amount is accounted for.
        if (newTotalRefunded.compareTo(order.getTotalAmount()) >= 0) {
            order.transitionTo(OrderStatus.REFUNDED);
            orderRepository.save(order);

            payment.markRefunded();
            paymentRepository.save(payment);

        }

        outboxService.publishEvent(
                "REFUND_COMPLETED",
                "Refund",
                refund.getId().toString(),
                Map.of("orderId", order.getId(), "returnRequestId", returnReq.getId(),
                        "amount", refund.getAmount(), "refundId", refund.getId())
        );

        log.info("Issued refund {} for order {}: amount {} {} by {}",
                refund.getId(), order.getOrderNumber(), refund.getAmount(), refund.getCurrency(), actor.getEmail());

        return RefundResponse.from(refund);
    }

    @Transactional(readOnly = true)
    public List<ReturnResponse> getCustomerReturns(User customer) {
        return returnRepository.findByCustomerId(customer.getId()).stream()
                .map(ReturnResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReturnResponse> getSellerReturns(User sellerUser) {
        if (sellerUser.getRole() == Role.ADMIN) {
            return returnRepository.findAll().stream()
                    .map(ReturnResponse::from)
                    .toList();
        }
        Seller seller = sellerRepository.findByUserId(sellerUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Seller profile not found for user: " + sellerUser.getId()));
        return returnRepository.findBySellerId(seller.getId()).stream()
                .map(ReturnResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReturnResponse> getOrderReturns(UUID orderId, User user) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        boolean isAdmin = user.getRole() == Role.ADMIN;
        boolean isOwner = order.getCustomer().getId().equals(user.getId());
        if (!isAdmin && !isOwner) {
            if (user.getRole() == Role.SELLER) {
                Seller seller = sellerRepository.findByUserId(user.getId())
                        .orElseThrow(() -> new UnauthorizedException("You are not authorized to view return requests for this order"));
                boolean participates = order.getItems().stream()
                        .anyMatch(item -> item.getSeller() != null && seller.getId().equals(item.getSeller().getId()));
                if (participates) {
                    return returnRepository.findByOrderId(orderId).stream()
                            .filter(r -> r.getSeller().getId().equals(seller.getId()))
                            .map(ReturnResponse::from)
                            .toList();
                }
            }
            throw new UnauthorizedException("You are not authorized to view return requests for this order");
        }
        return returnRepository.findByOrderId(orderId).stream()
                .map(ReturnResponse::from)
                .toList();
    }

    private void validateSellerOwnership(Seller seller, User sellerUser) {
        if (sellerUser.getRole() != Role.ADMIN
                && !seller.getUser().getId().equals(sellerUser.getId())) {
            throw new UnauthorizedException("You are not authorized to manage returns for another seller's store");
        }
    }
}
