package com.operationspilot.order;

import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.inventory.domain.StockReservation;
import com.operationspilot.inventory.repository.StockReservationRepository;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderStatus;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.order.worker.ReservationExpiryWorker;
import com.operationspilot.outbox.service.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReservationExpiryWorkerTest {

    @Mock
    private StockReservationRepository reservationRepository;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OutboxService outboxService;

    private ReservationExpiryWorker worker;

    @BeforeEach
    void setUp() {
        worker = new ReservationExpiryWorker(reservationRepository, inventoryService, orderRepository, outboxService);
    }

    @Test
    @DisplayName("Should release inventory and transition order to EXPIRED when reservations expire")
    void shouldReleaseAndExpireOrders() {
        UUID orderId = UUID.randomUUID();
        StockReservation reservation = new StockReservation(UUID.randomUUID(), orderId, "SKU-EXP-1", 3, Instant.now().minusSeconds(60));

        User customer = new User(UUID.randomUUID(), "c@c.com", "h", "C", Role.CUSTOMER);
        Order order = new Order(orderId, "ORD-EXP-1", customer, BigDecimal.valueOf(50), "USD", "Address");

        when(reservationRepository.findExpiredPendingReservations(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(reservation));
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        worker.sweepExpiredReservations();

        verify(inventoryService).releaseReservation(orderId, "EXPIRED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.EXPIRED);
        verify(orderRepository).save(order);
        verify(outboxService).publishEvent(eq("ORDER_EXPIRED"), eq("Order"), eq(orderId.toString()), any());
    }

    @Test
    @DisplayName("Should isolate failure on one expired order so remaining orders still expire cleanly")
    void shouldIsolateOrderExpiryFailuresAcrossOrders() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());
        worker.setTransactionManager(txManager);

        UUID failingOrderId = UUID.randomUUID();
        UUID healthyOrderId = UUID.randomUUID();
        StockReservation r1 = new StockReservation(UUID.randomUUID(), failingOrderId, "SKU-1", 1, Instant.now().minusSeconds(60));
        StockReservation r2 = new StockReservation(UUID.randomUUID(), healthyOrderId, "SKU-2", 2, Instant.now().minusSeconds(60));

        User customer = new User(UUID.randomUUID(), "c2@c.com", "h", "C2", Role.CUSTOMER);
        Order healthyOrder = new Order(healthyOrderId, "ORD-EXP-2", customer, BigDecimal.valueOf(25), "USD", "Address");

        when(reservationRepository.findExpiredPendingReservations(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(r1, r2));
        doNothing().when(inventoryService).releaseReservation(healthyOrderId, "EXPIRED");
        doThrow(new RuntimeException("Simulated DB lock timeout")).when(inventoryService).releaseReservation(failingOrderId, "EXPIRED");
        when(orderRepository.findByIdWithLock(healthyOrderId)).thenReturn(Optional.of(healthyOrder));

        worker.sweepExpiredReservations();

        verify(txManager, times(1)).rollback(any());
        verify(txManager, times(1)).commit(any());
        assertThat(healthyOrder.getStatus()).isEqualTo(OrderStatus.EXPIRED);
        verify(outboxService).publishEvent(eq("ORDER_EXPIRED"), eq("Order"), eq(healthyOrderId.toString()), any());
    }
}
