package com.operationspilot.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.audit.repository.AuditLogRepository;
import com.operationspilot.cart.dto.CartItemResponse;
import com.operationspilot.cart.dto.CartResponse;
import com.operationspilot.cart.service.CartService;
import com.operationspilot.catalog.domain.Category;
import com.operationspilot.catalog.domain.Product;
import com.operationspilot.catalog.repository.CategoryRepository;
import com.operationspilot.catalog.repository.ProductRepository;
import com.operationspilot.chat.domain.ChatConversation;
import com.operationspilot.chat.domain.ChatMessage;
import com.operationspilot.chat.domain.ChatSender;
import com.operationspilot.chat.dto.ChatMessageRequest;
import com.operationspilot.chat.dto.ChatMessageResponse;
import com.operationspilot.chat.repository.ChatConversationRepository;
import com.operationspilot.chat.repository.ChatMessageRepository;
import com.operationspilot.chat.service.ChatbotService;
import com.operationspilot.fulfilment.domain.Shipment;
import com.operationspilot.fulfilment.repository.ShipmentRepository;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.inventory.domain.Inventory;
import com.operationspilot.inventory.repository.InventoryRepository;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderItem;
import com.operationspilot.order.domain.OrderStatus;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.reporting.dto.OperationalMetricsResponse;
import com.operationspilot.reporting.service.ReportingService;
import com.operationspilot.returns.repository.ReturnRequestRepository;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.domain.SellerStatus;
import com.operationspilot.seller.repository.SellerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatbotServiceTest {

    @Mock private ChatConversationRepository conversationRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private UserRepository userRepository;
    @Mock private ProductRepository productRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private CartService cartService;
    @Mock private InventoryRepository inventoryRepository;
    @Mock private SellerRepository sellerRepository;
    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ReturnRequestRepository returnRequestRepository;
    @Mock private ReportingService reportingService;
    @Mock private AuditLogRepository auditLogRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ChatbotService chatbotService;

    private User customerUser;
    private User sellerUser;
    private User adminUser;
    private Seller seller;

    @BeforeEach
    void setUp() {
        chatbotService = new ChatbotService(
                conversationRepository,
                messageRepository,
                userRepository,
                productRepository,
                categoryRepository,
                orderRepository,
                cartService,
                inventoryRepository,
                sellerRepository,
                shipmentRepository,
                returnRequestRepository,
                reportingService,
                auditLogRepository,
                objectMapper
        );

        customerUser = new User(UUID.randomUUID(), "customer@stockflow.com", "hash", "Alice Customer", Role.CUSTOMER);
        sellerUser = new User(UUID.randomUUID(), "seller@stockflow.com", "hash", "Bob Seller", Role.SELLER);
        adminUser = new User(UUID.randomUUID(), "admin@stockflow.com", "hash", "Carol Admin", Role.ADMIN);

        seller = new Seller(UUID.randomUUID(), sellerUser, "Tech Haven Store", "seller@techhaven.com", SellerStatus.ACTIVE);

        lenient().when(conversationRepository.save(any(ChatConversation.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(messageRepository.save(any(ChatMessage.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    @DisplayName("Guest: Search products returns active catalog matching items")
    void shouldReturnProductSearchForGuest() {
        Category cat = new Category(UUID.randomUUID(), "Audio", "audio", "Headphones & speakers", null);
        Product product = new Product(UUID.randomUUID(), seller, cat, "Wireless Noise-Cancelling Headphones", "Pro audio", new BigDecimal("199.99"), "USD");
        Inventory inv = new Inventory(UUID.randomUUID(), "SKU-AUDIO-1", product, seller, 20);

        when(productRepository.searchPublicCatalog(any(), any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of(product)));
        when(inventoryRepository.findByProductId(product.getId())).thenReturn(Optional.of(inv));

        ChatMessageRequest request = new ChatMessageRequest("Show me headphones", "sess-123", null);
        ChatMessageResponse response = chatbotService.processMessage(request, null);

        assertThat(response.sender()).isEqualTo(ChatSender.ASSISTANT);
        assertThat(response.intent()).isEqualTo("CATALOG_SEARCH_RESULTS");
        assertThat(response.content()).contains("Wireless Noise-Cancelling Headphones");
        assertThat(response.content()).contains("SKU-AUDIO-1");
        assertThat(response.suggestedActions()).isNotEmpty();
    }

    @Test
    @DisplayName("Guest: Inquiring about personal orders directs to authentication without exposing passwords when disabled")
    void shouldDirectGuestToLoginWhenCheckingOrders() {
        ChatMessageRequest request = new ChatMessageRequest("Where is my order?", "sess-123", null);
        ChatMessageResponse disabledResponse = chatbotService.processMessage(request, null);

        assertThat(disabledResponse.intent()).isEqualTo("AUTH_REQUIRED");
        assertThat(disabledResponse.content()).contains("Authentication Required");
        assertThat(disabledResponse.content()).doesNotContain("Password123!");
        assertThat(disabledResponse.content()).doesNotContain("customer@stockflow.com");

        chatbotService.setDemoSeedEnabled(true);
        ChatMessageResponse enabledResponse = chatbotService.processMessage(request, null);
        assertThat(enabledResponse.intent()).isEqualTo("AUTH_REQUIRED");
        assertThat(enabledResponse.content()).contains("customer@stockflow.com");
    }

    @Test
    @DisplayName("Customer: Look up specific order with tracking and BOLA authorization check")
    void shouldReturnOrderDetailsForAuthorizedCustomer() {
        Order order = new Order(UUID.randomUUID(), "ORD-20261103-0001", customerUser, new BigDecimal("199.99"), "USD", "123 Main St");
        order.transitionTo(OrderStatus.CONFIRMED);
        order.addItem(new OrderItem(UUID.randomUUID(), order, seller, UUID.randomUUID(), "SKU-AUDIO-1", "Pro Headphones", new BigDecimal("199.99"), 1, BigDecimal.ZERO, "USD"));

        when(orderRepository.findByOrderNumber("ORD-20261103-0001")).thenReturn(Optional.of(order));
        when(shipmentRepository.findByOrderId(order.getId())).thenReturn(Collections.emptyList());

        ChatMessageRequest request = new ChatMessageRequest("Check status of ORD-20261103-0001", "sess-cust", null);
        ChatMessageResponse response = chatbotService.processMessage(request, customerUser);

        assertThat(response.intent()).isEqualTo("ORDER_DETAILS");
        assertThat(response.content()).contains("ORD-20261103-0001");
        assertThat(response.content()).contains("CONFIRMED");
        assertThat(response.content()).contains("Pro Headphones");
        assertThat(response.content()).contains("eligible for pre-fulfilment cancellation");
    }

    @Test
    @DisplayName("Customer BOLA Defense: Cannot inspect peer customer's order")
    void shouldPreventCrossCustomerOrderInspection() {
        User otherCustomer = new User(UUID.randomUUID(), "other@stockflow.com", "hash", "Other User", Role.CUSTOMER);
        Order peerOrder = new Order(UUID.randomUUID(), "ORD-PEER-9999", otherCustomer, new BigDecimal("89.99"), "USD", "456 Other Way");
        peerOrder.transitionTo(OrderStatus.CONFIRMED);
        peerOrder.transitionTo(OrderStatus.SHIPPED);
        peerOrder.transitionTo(OrderStatus.DELIVERED);

        when(orderRepository.findByOrderNumber("ORD-PEER-9999")).thenReturn(Optional.of(peerOrder));

        ChatMessageRequest request = new ChatMessageRequest("Where is ORD-PEER-9999?", "sess-cust", null);
        ChatMessageResponse response = chatbotService.processMessage(request, customerUser);

        assertThat(response.intent()).isEqualTo("ORDER_NOT_FOUND_BOLA");
        assertThat(response.content()).contains("was not found under your account");
    }

    @Test
    @DisplayName("Customer: Inspect active cart items and subtotal")
    void shouldInspectCustomerCart() {
        CartItemResponse item = new CartItemResponse(UUID.randomUUID(), UUID.randomUUID(), "SKU-AUDIO-1", "Pro Headphones", new BigDecimal("199.99"), "USD", 1, new BigDecimal("199.99"));
        CartResponse cart = new CartResponse(UUID.randomUUID(), customerUser.getId(), List.of(item), new BigDecimal("199.99"), "USD", 1);

        when(cartService.getCart(customerUser)).thenReturn(cart);

        ChatMessageRequest request = new ChatMessageRequest("What is in my cart?", "sess-cust", null);
        ChatMessageResponse response = chatbotService.processMessage(request, customerUser);

        assertThat(response.intent()).isEqualTo("CART_SUMMARY");
        assertThat(response.content()).contains("Your Current Cart");
        assertThat(response.content()).contains("Pro Headphones");
        assertThat(response.content()).contains("199.99 USD");
    }

    @Test
    @DisplayName("Seller: Low-stock query reports inventory below threshold for seller")
    void shouldReportLowStockForSeller() {
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));

        Category cat = new Category(UUID.randomUUID(), "Audio", "audio", "Sound", null);
        Product p = new Product(UUID.randomUUID(), seller, cat, "Audio Cable", "Aux", new BigDecimal("15.00"), "USD");
        Inventory lowInv = new Inventory(UUID.randomUUID(), "SKU-AUX-1", p, seller, 3);

        when(inventoryRepository.findLowStock(10)).thenReturn(List.of(lowInv));

        ChatMessageRequest request = new ChatMessageRequest("Show my low stock items", "sess-seller", null);
        ChatMessageResponse response = chatbotService.processMessage(request, sellerUser);

        assertThat(response.intent()).isEqualTo("SELLER_LOW_STOCK");
        assertThat(response.content()).contains("Low Stock Alert for Tech Haven Store");
        assertThat(response.content()).contains("SKU-AUX-1");
        assertThat(response.content()).contains("Available: **3** units");
    }

    @Test
    @DisplayName("Admin: Query platform operational metrics and gross revenue")
    void shouldReturnPlatformMetricsForAdmin() {
        OperationalMetricsResponse metrics = new OperationalMetricsResponse(
                45L,
                new BigDecimal("14500.50"),
                "USD",
                Map.of("CONFIRMED", 10L, "SHIPPED", 15L, "DELIVERED", 20L),
                2L,
                120L,
                0L
        );
        when(reportingService.getOperationalMetrics()).thenReturn(metrics);

        ChatMessageRequest request = new ChatMessageRequest("Show platform metrics and revenue", "sess-admin", null);
        ChatMessageResponse response = chatbotService.processMessage(request, adminUser);

        assertThat(response.intent()).isEqualTo("ADMIN_METRICS_REPORT");
        assertThat(response.content()).contains("14500.50 USD");
        assertThat(response.content()).contains("Total Orders:** 45");
        assertThat(response.content()).contains("`DELIVERED`: 20");
    }

    @Test
    @DisplayName("Admin: Outbox queue status query reports transactional outbox telemetry")
    void shouldReturnOutboxQueueTelemetryForAdmin() {
        ChatMessageRequest request = new ChatMessageRequest("Check outbox queue status", "sess-admin", null);
        ChatMessageResponse response = chatbotService.processMessage(request, adminUser);

        assertThat(response.intent()).isEqualTo("ADMIN_OUTBOX_HEALTH");
        assertThat(response.content()).contains("SKIP LOCKED");
        assertThat(response.content()).contains("Dual-Write Immunity");
    }

    @Test
    @DisplayName("SKU Pattern: Direct SKU query returns product details and seller ledger breakdown")
    void shouldLookupSkuDetailsForValidAndUnknownSku() {
        Category cat = new Category(UUID.randomUUID(), "Audio", "audio", "Headphones", null);
        Product product = new Product(UUID.randomUUID(), seller, cat, "Studio Monitor", "Balanced audio", new BigDecimal("249.99"), "USD");
        Inventory inv = new Inventory(UUID.randomUUID(), "SKU-AUDIO-1", product, seller, 20);

        when(inventoryRepository.findBySku("SKU-AUDIO-1")).thenReturn(Optional.of(inv));
        when(inventoryRepository.findBySku("SKU-MISSING-99")).thenReturn(Optional.empty());

        ChatMessageResponse found = chatbotService.processMessage(
                new ChatMessageRequest("Tell me about SKU-AUDIO-1", "sess-seller", null), sellerUser);
        assertThat(found.intent()).isEqualTo("SKU_DETAILS");
        assertThat(found.content()).contains("Studio Monitor");
        assertThat(found.content()).contains("Available Stock:** **20**");
        assertThat(found.content()).contains("On-hand `20`");

        ChatMessageResponse missing = chatbotService.processMessage(
                new ChatMessageRequest("Check SKU-MISSING-99", "sess-guest", null), null);
        assertThat(missing.intent()).isEqualTo("SKU_NOT_FOUND");
        assertThat(missing.content()).contains("SKU-MISSING-99");
    }

    @Test
    @DisplayName("Seller: Shipping health query routes to seller shipments list instead of generic shipping FAQ")
    void shouldRouteSellerShippingHealthQueryToShipmentsList() {
        Order order = new Order(UUID.randomUUID(), "ORD-SHIP-1", customerUser, new BigDecimal("99.00"), "USD", "789 Oak Ave");
        order.transitionTo(OrderStatus.CONFIRMED);
        Shipment shipment = new Shipment(UUID.randomUUID(), order, seller, "FedEx", "TRK-HEALTH-1");

        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(shipmentRepository.findBySellerId(seller.getId())).thenReturn(List.of(shipment));

        ChatMessageResponse response = chatbotService.processMessage(
                new ChatMessageRequest("Check shipping and fulfillment health", "sess-seller", null), sellerUser);

        assertThat(response.intent()).isEqualTo("SELLER_SHIPMENTS_LIST");
        assertThat(response.content()).contains("ORD-SHIP-1");
        assertThat(response.content()).contains("TRK-HEALTH-1");
    }

    @Test
    @DisplayName("Customer: Cancellation query lists currently eligible cancellable orders")
    void shouldListEligibleOrdersForCustomerCancellationQuery() {
        Order confirmedOrder = new Order(UUID.randomUUID(), "ORD-20261103-0099", customerUser, new BigDecimal("149.00"), "USD", "10 Elm St");
        confirmedOrder.transitionTo(OrderStatus.CONFIRMED);

        when(orderRepository.findByCustomerIdOrderByCreatedAtDesc(any(), any()))
                .thenReturn(new PageImpl<>(List.of(confirmedOrder)));

        ChatMessageResponse response = chatbotService.processMessage(
                new ChatMessageRequest("Can I cancel my pending order?", "sess-cust", null), customerUser);

        assertThat(response.intent()).isEqualTo("CANCELLATION_INFO");
        assertThat(response.content()).contains("Your Currently Eligible Orders");
        assertThat(response.content()).contains("ORD-20261103-0099");
    }

    @Test
    @DisplayName("Guest BOLA Defense: Guest cannot access authenticated session history or hijack bound thread")
    void shouldIsolateGuestFromAuthenticatedSessionConversations() {
        ChatConversation boundConv = new ChatConversation(UUID.randomUUID(), customerUser, "shared-sess", "CUSTOMER", "My Orders");
        when(conversationRepository.findBySessionIdAndUserIsNullOrderByUpdatedAtDesc("shared-sess")).thenReturn(List.of());
        when(conversationRepository.findTopBySessionIdAndUserIsNullOrderByUpdatedAtDesc("shared-sess")).thenReturn(Optional.empty());
        when(conversationRepository.findById(boundConv.getId())).thenReturn(Optional.of(boundConv));

        assertThat(chatbotService.getUserConversations(null, "shared-sess")).isEmpty();
        verify(conversationRepository).findBySessionIdAndUserIsNullOrderByUpdatedAtDesc("shared-sess");

        ChatMessageResponse freshGuest = chatbotService.processMessage(
                new ChatMessageRequest("help", "shared-sess", null), null);
        assertThat(freshGuest.conversationId()).isNotEqualTo(boundConv.getId());
        verify(conversationRepository).findTopBySessionIdAndUserIsNullOrderByUpdatedAtDesc("shared-sess");

        assertThatThrownBy(() -> chatbotService.processMessage(
                new ChatMessageRequest("Hi", "shared-sess", boundConv.getId()), null))
                .isInstanceOf(com.operationspilot.common.exception.UnauthorizedException.class);
    }
}
