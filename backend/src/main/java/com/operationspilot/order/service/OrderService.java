package com.operationspilot.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.cart.domain.Cart;
import com.operationspilot.cart.domain.CartItem;
import com.operationspilot.cart.repository.CartItemRepository;
import com.operationspilot.cart.repository.CartRepository;
import com.operationspilot.catalog.domain.Product;
import com.operationspilot.catalog.repository.ProductRepository;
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
import com.operationspilot.order.dto.CancelOrderRequest;
import com.operationspilot.order.dto.CheckoutRequest;
import com.operationspilot.order.dto.OrderResponse;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import com.operationspilot.payment.domain.PaymentStatus;
import com.operationspilot.payment.repository.PaymentRepository;
import com.operationspilot.outbox.service.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;
    private final InventoryService inventoryService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final int reservationTtlMinutes;
    private OrganizationMembershipRepository organizationMembershipRepository;

    public OrderService(OrderRepository orderRepository,
                        CartRepository cartRepository,
                        CartItemRepository cartItemRepository,
                        ProductRepository productRepository,
                        InventoryService inventoryService,
                        OutboxService outboxService,
                        IdempotencyService idempotencyService,
                        ObjectMapper objectMapper,
                        @Value("${operationspilot.reservation.ttl-minutes:15}") int reservationTtlMinutes) {
        this(orderRepository, null, cartRepository, cartItemRepository, productRepository, inventoryService,
                outboxService, idempotencyService, objectMapper, reservationTtlMinutes);
    }

    @Autowired
    public OrderService(OrderRepository orderRepository,
                        PaymentRepository paymentRepository,
                        CartRepository cartRepository,
                        CartItemRepository cartItemRepository,
                        ProductRepository productRepository,
                        InventoryService inventoryService,
                        OutboxService outboxService,
                        IdempotencyService idempotencyService,
                        ObjectMapper objectMapper,
                        @Value("${operationspilot.reservation.ttl-minutes:15}") int reservationTtlMinutes) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.productRepository = productRepository;
        this.inventoryService = inventoryService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.reservationTtlMinutes = reservationTtlMinutes;
    }

    @Autowired(required = false)
    public void setOrganizationMembershipRepository(OrganizationMembershipRepository organizationMembershipRepository) {
        this.organizationMembershipRepository = organizationMembershipRepository;
    }

    /**
     * Executes idempotent checkout orchestration.
     */
    @Transactional
    public OrderResponse checkout(CheckoutRequest request, String idempotencyKey, User customer) {
        // Check idempotency cache first
        Optional<String> cachedResponse = idempotencyService.acquireOrVerify(idempotencyKey, customer, request);
        if (cachedResponse.isPresent()) {
            try {
                return objectMapper.readValue(cachedResponse.get(), OrderResponse.class);
            } catch (Exception e) {
                log.error("Failed to deserialize cached order response for key: {}", idempotencyKey, e);
            }
        }

        try {
            OrderResponse response = executeCheckoutTransaction(request, customer);
            idempotencyService.recordSuccess(idempotencyKey, customer, 201, response);
            return response;
        } catch (RuntimeException e) {
            idempotencyService.releaseKeyOnFailure(idempotencyKey, customer);
            throw e;
        }
    }

    @Transactional
    public OrderResponse executeCheckoutTransaction(CheckoutRequest request, User customer) {
        Cart cart = cartRepository.findByUserId(customer.getId())
                .orElseThrow(() -> new BusinessRuleViolationException("Cart is empty"));

        List<CartItem> cartItems = cart.getItems();
        if (cartItems.isEmpty()) {
            throw new BusinessRuleViolationException("Cart is empty");
        }

        // Validate products and compute totals using trusted catalog data
        Money total = null;
        Map<String, Integer> skuQuantities = new HashMap<>();

        for (CartItem item : cartItems) {
            Product product = productRepository.findById(item.getProduct().getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + item.getProduct().getId()));

            if (!product.isActive()) {
                throw new BusinessRuleViolationException("Product '" + product.getTitle() + "' is no longer available.");
            }

            Money itemPrice = Money.of(product.getPrice(), product.getCurrency()).multiply(item.getQuantity());
            if (total == null) {
                total = itemPrice;
            } else {
                if (!total.currency().equalsIgnoreCase(product.getCurrency())) {
                    throw new BusinessRuleViolationException("Cannot mix different product currencies in a single order");
                }
                total = total.add(itemPrice);
            }
            skuQuantities.put(item.getSku(), item.getQuantity());
        }

        String orderNumber = "ORD-" + System.currentTimeMillis() + "-" + (1000 + new Random().nextInt(9000));
        Order order = new Order(
                UUID.randomUUID(),
                orderNumber,
                customer,
                total.amount(),
                total.currency(),
                request.shippingAddress().trim()
        );

        // Capture immutable snapshots of ordered items
        for (CartItem item : cartItems) {
            Product product = item.getProduct();
            OrderItem orderItem = new OrderItem(
                    UUID.randomUUID(),
                    order,
                    product.getSeller(),
                    product.getId(),
                    item.getSku(),
                    product.getTitle(), // Snapshot title
                    product.getPrice(), // Snapshot price
                    item.getQuantity(),
                    BigDecimal.ZERO,
                    product.getCurrency()
            );
            order.addItem(orderItem);
        }

        order = orderRepository.save(order);

        // Atomically reserve inventory with deterministic lock ordering
        Instant expiresAt = Instant.now().plus(reservationTtlMinutes, ChronoUnit.MINUTES);
        inventoryService.reserveStockForOrder(order.getId(), skuQuantities, expiresAt);

        // Record outbox event for asynchronous notification / order saga
        outboxService.publishEvent(
                "ORDER_CREATED",
                "Order",
                order.getId().toString(),
                Map.of(
                        "orderId", order.getId(),
                        "orderNumber", order.getOrderNumber(),
                        "totalAmount", order.getTotalAmount(),
                        "currency", order.getCurrency(),
                        "expiresAt", expiresAt
                )
        );

        // Clear cart
        cartItemRepository.deleteByCartId(cart.getId());
        cart.getItems().clear();
        cart.touch();
        cartRepository.save(cart);

        log.info("Created order {} with total {} {} for customer {}",
                order.getOrderNumber(), order.getTotalAmount(), order.getCurrency(), customer.getEmail());

        return OrderResponse.from(order);
    }

    @Transactional
    public OrderResponse cancelOrder(UUID orderId, CancelOrderRequest request, User user, boolean isAdmin) {
        Order order = orderRepository.findByIdWithLock(orderId)
                .or(() -> orderRepository.findById(orderId))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        // Ownership enforcement
        if (!isAdmin && !order.getCustomer().getId().equals(user.getId())) {
            throw new UnauthorizedException("You are not authorized to cancel this order");
        }

        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new BusinessRuleViolationException(
                    "Only unpaid orders (PENDING_PAYMENT) can be cancelled directly. Use returns & refunds for paid orders.");
        }

        if (paymentRepository != null && paymentRepository.findByOrderId(orderId).stream()
                .anyMatch(payment -> payment.getStatus() == PaymentStatus.PENDING
                        || payment.getStatus() == PaymentStatus.UNCERTAIN)) {
            throw new BusinessRuleViolationException(
                    "Order cannot be cancelled while payment is pending or awaiting reconciliation");
        }

        order.transitionTo(OrderStatus.CANCELLED);
        orderRepository.save(order);

        // Release inventory reservation
        inventoryService.releaseReservation(order.getId(), "CUSTOMER_CANCELLED: " + request.reason());

        outboxService.publishEvent(
                "ORDER_CANCELLED",
                "Order",
                order.getId().toString(),
                Map.of(
                        "orderId", order.getId(),
                        "reason", request.reason(),
                        "cancelledBy", user.getEmail()
                )
        );

        log.info("Order {} cancelled by user {}. Reason: {}", order.getOrderNumber(), user.getEmail(), request.reason());
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(UUID orderId, User user) {
        return getOrderById(orderId, user, null, null);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(UUID orderId, User user, UUID sellerId, UUID organizationId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        boolean isAdmin = user.getRole() == Role.ADMIN;
        boolean isOwner = order.getCustomer().getId().equals(user.getId());
        if (isAdmin || isOwner) {
            return OrderResponse.from(order);
        }

        if (user.getRole() == Role.SELLER && sellerId != null) {
            boolean sellerParticipates = order.getItems().stream()
                    .anyMatch(item -> item.getSeller() != null && sellerId.equals(item.getSeller().getId()));
            if (sellerParticipates) {
                return OrderResponse.forSeller(order, sellerId);
            }
        }

        if ((user.getRole() == Role.OWNER || user.getRole() == Role.OPERATOR) && organizationId != null) {
            if (organizationMembershipRepository == null || orderHasOrganizationSeller(order, organizationId)) {
                return OrderResponse.from(order);
            }
        }

        throw new UnauthorizedException("You are not authorized to view this order");
    }

    private boolean orderHasOrganizationSeller(Order order, UUID organizationId) {
        return order.getItems().stream()
                .map(OrderItem::getSeller)
                .filter(Objects::nonNull)
                .map(seller -> seller.getUser())
                .filter(Objects::nonNull)
                .anyMatch(sellerUser -> organizationMembershipRepository
                        .findByOrganizationIdAndUserId(organizationId, sellerUser.getId())
                        .map(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                        .orElse(false));
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> getCustomerOrders(User user, Pageable pageable) {
        return orderRepository.findByCustomerIdOrderByCreatedAtDesc(user.getId(), pageable)
                .map(OrderResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> getAllOrders(Pageable pageable) {
        return orderRepository.findAllByOrderByCreatedAtDesc(pageable)
                .map(OrderResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> getOrganizationOrders(UUID organizationId, Pageable pageable) {
        return orderRepository.findOrdersContainingOrganization(organizationId, pageable)
                .map(OrderResponse::from);
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> getSellerOrders(UUID sellerId, Pageable pageable) {
        return orderRepository.findOrdersContainingSeller(sellerId, pageable)
                .map(order -> OrderResponse.forSeller(order, sellerId));
    }
}
