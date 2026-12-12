package com.operationspilot.fulfilment;

import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.fulfilment.domain.Shipment;
import com.operationspilot.fulfilment.domain.ShipmentStatus;
import com.operationspilot.fulfilment.dto.CreateShipmentRequest;
import com.operationspilot.fulfilment.dto.ShipmentResponse;
import com.operationspilot.fulfilment.repository.ShipmentRepository;
import com.operationspilot.fulfilment.service.FulfilmentService;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderItem;
import com.operationspilot.order.domain.OrderStatus;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.outbox.service.OutboxService;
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
class FulfilmentServiceTest {

    @Mock
    private ShipmentRepository shipmentRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private SellerRepository sellerRepository;

    @Mock
    private OutboxService outboxService;

    private FulfilmentService fulfilmentService;

    private User sellerUser;
    private Seller seller;
    private Order confirmedOrder;

    @BeforeEach
    void setUp() {
        fulfilmentService = new FulfilmentService(shipmentRepository, orderRepository, sellerRepository, outboxService);

        sellerUser = new User(UUID.randomUUID(), "seller@stockflow.com", "hash", "Seller", Role.SELLER);
        seller = new Seller(UUID.randomUUID(), sellerUser, "TechStore", "seller@stockflow.com", SellerStatus.ACTIVE);

        User customer = new User(UUID.randomUUID(), "buyer@stockflow.com", "hash", "Buyer", Role.CUSTOMER);
        confirmedOrder = new Order(UUID.randomUUID(), "ORD-555", customer, BigDecimal.valueOf(100), "USD", "123 Street");
        confirmedOrder.transitionTo(OrderStatus.CONFIRMED);

        OrderItem item = new OrderItem(UUID.randomUUID(), confirmedOrder, seller, UUID.randomUUID(), "SKU-TECH", "Gadget",
                BigDecimal.valueOf(100), 1, BigDecimal.ZERO, "USD");
        confirmedOrder.addItem(item);
    }

    @Test
    @DisplayName("Should successfully create shipment for confirmed order and transition order to SHIPPED")
    void shouldCreateShipmentForConfirmedOrder() {
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(orderRepository.findById(confirmedOrder.getId())).thenReturn(Optional.of(confirmedOrder));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));

        CreateShipmentRequest request = new CreateShipmentRequest(confirmedOrder.getId(), "FedEx", "TRK-98765");
        ShipmentResponse response = fulfilmentService.createShipment(request, sellerUser);

        assertThat(response).isNotNull();
        assertThat(response.carrier()).isEqualTo("FedEx");
        assertThat(response.trackingNumber()).isEqualTo("TRK-98765");
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.SHIPPED);

        verify(outboxService).publishEvent(eq("SHIPMENT_CREATED"), eq("Shipment"), any(), any());
    }

    @Test
    @DisplayName("Should reject shipment creation for unconfirmed/unpaid order")
    void shouldRejectShipmentForUnpaidOrder() {
        Order unpaidOrder = new Order(UUID.randomUUID(), "ORD-UNPAID", sellerUser, BigDecimal.TEN, "USD", "Addr");
        // Remains in PENDING_PAYMENT

        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(orderRepository.findById(unpaidOrder.getId())).thenReturn(Optional.of(unpaidOrder));

        CreateShipmentRequest request = new CreateShipmentRequest(unpaidOrder.getId(), "DHL", "TRK-000");

        assertThatThrownBy(() -> fulfilmentService.createShipment(request, sellerUser))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Order cannot be fulfilled in status PENDING_PAYMENT");
    }

    @Test
    @DisplayName("Should prevent unauthorized third party from viewing order shipments (BOLA enforcement)")
    void shouldEnforceBOLAOnShipmentQuery() {
        when(orderRepository.findById(confirmedOrder.getId())).thenReturn(Optional.of(confirmedOrder));

        User intruder = new User(UUID.randomUUID(), "intruder@stockflow.com", "hash", "Intruder", Role.CUSTOMER);

        assertThatThrownBy(() -> fulfilmentService.getShipmentsForOrder(confirmedOrder.getId(), intruder))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("You are not authorized to view shipments for this order");
    }

    @Test
    @DisplayName("Seller can view only their own shipment on a multi-seller order")
    void sellerShipmentQueryHidesOtherSellersTracking() {
        User secondSellerUser = new User(UUID.randomUUID(), "seller2@stockflow.com", "hash", "Seller Two", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondSellerUser, "SecondStore", "seller2@stockflow.com", SellerStatus.ACTIVE);
        confirmedOrder.addItem(new OrderItem(UUID.randomUUID(), confirmedOrder, secondSeller, UUID.randomUUID(), "SKU-TWO", "Second item",
                BigDecimal.valueOf(25), 1, BigDecimal.ZERO, "USD"));
        Shipment ownShipment = new Shipment(UUID.randomUUID(), confirmedOrder, seller, "FedEx", "TRK-OWN");
        Shipment otherShipment = new Shipment(UUID.randomUUID(), confirmedOrder, secondSeller, "DHL", "TRK-OTHER");
        when(orderRepository.findById(confirmedOrder.getId())).thenReturn(Optional.of(confirmedOrder));
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(shipmentRepository.findByOrderId(confirmedOrder.getId())).thenReturn(List.of(ownShipment, otherShipment));

        List<ShipmentResponse> responses = fulfilmentService.getShipmentsForOrder(confirmedOrder.getId(), sellerUser);

        assertThat(responses).extracting(ShipmentResponse::trackingNumber).containsExactly("TRK-OWN");
    }

    @Test
    @DisplayName("Should allow seller to view their dispatched shipments")
    void shouldRetrieveSellerShipments() {
        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        Shipment shipment = new Shipment(UUID.randomUUID(), confirmedOrder, seller, "FedEx", "TRK-111");
        when(shipmentRepository.findBySellerId(seller.getId())).thenReturn(List.of(shipment));

        List<ShipmentResponse> responses = fulfilmentService.getSellerShipments(sellerUser);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).trackingNumber()).isEqualTo("TRK-111");
    }

    @Test
    @DisplayName("BOLA Defense: Should reject delivery confirmation by unauthorized seller")
    void shouldRejectDeliveryConfirmationByUnauthorizedSeller() {
        confirmedOrder.transitionTo(OrderStatus.SHIPPED);
        Shipment shipment = new Shipment(UUID.randomUUID(), confirmedOrder, seller, "FedEx", "TRK-LOCK-1");
        User intruderSeller = new User(UUID.randomUUID(), "intruder@seller.com", "hash", "Intruder Seller", Role.SELLER);

        when(shipmentRepository.findById(shipment.getId())).thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> fulfilmentService.confirmDelivery(shipment.getId(), intruderSeller))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("not authorized to confirm delivery");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should allow owning seller to confirm delivery and transition order to DELIVERED")
    void shouldAllowOwningSellerToConfirmDelivery() {
        confirmedOrder.transitionTo(OrderStatus.SHIPPED);
        Shipment shipment = new Shipment(UUID.randomUUID(), confirmedOrder, seller, "FedEx", "TRK-DELIV-1");

        when(shipmentRepository.findById(shipment.getId())).thenReturn(Optional.of(shipment));
        when(orderRepository.findByIdWithLock(confirmedOrder.getId())).thenReturn(Optional.of(confirmedOrder));
        when(shipmentRepository.findByOrderId(confirmedOrder.getId())).thenReturn(List.of(shipment));

        ShipmentResponse response = fulfilmentService.confirmDelivery(shipment.getId(), sellerUser);

        assertThat(response.status()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        verify(shipmentRepository).save(shipment);
        verify(outboxService).publishEvent(eq("SHIPMENT_DELIVERED"), eq("Shipment"), eq(shipment.getId().toString()), any());
    }

    @Test
    @DisplayName("Multi-seller orders stay SHIPPED until every seller's shipment is delivered")
    void multiSellerOrderRequiresEveryShipmentForDelivery() {
        User secondSellerUser = new User(UUID.randomUUID(), "seller2@stockflow.com", "hash", "Seller Two", Role.SELLER);
        Seller secondSeller = new Seller(UUID.randomUUID(), secondSellerUser, "SecondStore", "seller2@stockflow.com", SellerStatus.ACTIVE);
        confirmedOrder.addItem(new OrderItem(UUID.randomUUID(), confirmedOrder, secondSeller, UUID.randomUUID(), "SKU-TWO", "Second item",
                BigDecimal.valueOf(25), 1, BigDecimal.ZERO, "USD"));

        when(sellerRepository.findByUserId(sellerUser.getId())).thenReturn(Optional.of(seller));
        when(sellerRepository.findByUserId(secondSellerUser.getId())).thenReturn(Optional.of(secondSeller));
        when(orderRepository.findByIdWithLock(confirmedOrder.getId())).thenReturn(Optional.of(confirmedOrder));
        when(shipmentRepository.existsByOrderIdAndSellerId(confirmedOrder.getId(), seller.getId())).thenReturn(false);
        when(shipmentRepository.existsByOrderIdAndSellerId(confirmedOrder.getId(), secondSeller.getId())).thenReturn(false);
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));

        Shipment first = new Shipment(UUID.randomUUID(), confirmedOrder, seller, "Carrier", "TRACK-1");
        Shipment second = new Shipment(UUID.randomUUID(), confirmedOrder, secondSeller, "Carrier", "TRACK-2");
        when(shipmentRepository.findById(first.getId())).thenReturn(Optional.of(first));
        when(shipmentRepository.findById(second.getId())).thenReturn(Optional.of(second));
        when(shipmentRepository.findByOrderId(confirmedOrder.getId())).thenAnswer(i -> List.of(first, second));

        fulfilmentService.createShipment(new CreateShipmentRequest(confirmedOrder.getId(), "Carrier", "TRACK-1"), sellerUser);
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.SHIPPED);
        fulfilmentService.createShipment(new CreateShipmentRequest(confirmedOrder.getId(), "Carrier", "TRACK-2"), secondSellerUser);
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.SHIPPED);

        fulfilmentService.confirmDelivery(first.getId(), sellerUser);
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.SHIPPED);
        fulfilmentService.confirmDelivery(second.getId(), secondSellerUser);
        assertThat(confirmedOrder.getStatus()).isEqualTo(OrderStatus.DELIVERED);
    }
}
