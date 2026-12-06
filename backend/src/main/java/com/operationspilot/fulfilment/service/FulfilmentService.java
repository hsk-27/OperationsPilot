package com.operationspilot.fulfilment.service;

import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.fulfilment.domain.Shipment;
import com.operationspilot.fulfilment.dto.CreateShipmentRequest;
import com.operationspilot.fulfilment.dto.ShipmentResponse;
import com.operationspilot.fulfilment.repository.ShipmentRepository;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderStatus;
import com.operationspilot.order.repository.OrderRepository;
import com.operationspilot.outbox.service.OutboxService;
import com.operationspilot.seller.domain.Seller;
import com.operationspilot.seller.repository.SellerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class FulfilmentService {

    private static final Logger log = LoggerFactory.getLogger(FulfilmentService.class);

    private final ShipmentRepository shipmentRepository;
    private final OrderRepository orderRepository;
    private final SellerRepository sellerRepository;
    private final OutboxService outboxService;

    public FulfilmentService(ShipmentRepository shipmentRepository,
                             OrderRepository orderRepository,
                             SellerRepository sellerRepository,
                             OutboxService outboxService) {
        this.shipmentRepository = shipmentRepository;
        this.orderRepository = orderRepository;
        this.sellerRepository = sellerRepository;
        this.outboxService = outboxService;
    }

    @Transactional
    public ShipmentResponse createShipment(CreateShipmentRequest request, User sellerUser) {
        Seller directSeller = sellerUser.getRole() == Role.ADMIN
                ? null
                : sellerRepository.findByUserId(sellerUser.getId())
                        .orElseThrow(() -> new ResourceNotFoundException("Seller profile not found for user: " + sellerUser.getId()));

        Order order = orderRepository.findById(request.orderId())
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + request.orderId()));

        // Enforce that order is paid and eligible for shipment
        if (order.getStatus() != OrderStatus.CONFIRMED && order.getStatus() != OrderStatus.PROCESSING) {
            throw new BusinessRuleViolationException(
                    "Order cannot be fulfilled in status " + order.getStatus() + ". Must be CONFIRMED or PROCESSING.");
        }

        if (order.getItems() == null || order.getItems().isEmpty()) {
            throw new BusinessRuleViolationException("Order has no items to fulfill");
        }

        Seller seller;
        if (sellerUser.getRole() == Role.ADMIN) {
            seller = sellerRepository.findByUserId(sellerUser.getId())
                    .orElseGet(() -> order.getItems().get(0).getSeller());
        } else {
            seller = directSeller;
            boolean sellerIsParticipant = order.getItems().stream()
                    .anyMatch(item -> item.getSeller().getId().equals(seller.getId()));
            if (!sellerIsParticipant) {
                throw new UnauthorizedException("You have no items in this order to fulfill");
            }
        }

        Shipment shipment = new Shipment(
                UUID.randomUUID(),
                order,
                seller,
                request.carrier().trim(),
                request.trackingNumber().trim()
        );
        shipment = shipmentRepository.save(shipment);

        // Transition order state to SHIPPED
        order.transitionTo(OrderStatus.SHIPPED);
        orderRepository.save(order);

        outboxService.publishEvent(
                "SHIPMENT_CREATED",
                "Shipment",
                shipment.getId().toString(),
                Map.of(
                        "orderId", order.getId(),
                        "carrier", shipment.getCarrier(),
                        "trackingNumber", shipment.getTrackingNumber()
                )
        );

        log.info("Shipment created for order {}: Carrier {}, Tracking {}",
                order.getOrderNumber(), shipment.getCarrier(), shipment.getTrackingNumber());

        return ShipmentResponse.from(shipment);
    }

    @Transactional
    public ShipmentResponse confirmDelivery(UUID shipmentId, User user) {
        Shipment shipment = shipmentRepository.findById(shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment not found: " + shipmentId));

        Order order = shipment.getOrder();

        if (user.getRole() != Role.ADMIN
                && !shipment.getSeller().getUser().getId().equals(user.getId())) {
            throw new UnauthorizedException("You are not authorized to confirm delivery for another seller's shipment");
        }

        shipment.markDelivered();
        shipmentRepository.save(shipment);

        order.transitionTo(OrderStatus.DELIVERED);
        orderRepository.save(order);

        outboxService.publishEvent(
                "SHIPMENT_DELIVERED",
                "Shipment",
                shipment.getId().toString(),
                Map.of("orderId", order.getId(), "deliveredAt", shipment.getDeliveredAt())
        );

        log.info("Delivery confirmed for shipment {} of order {}", shipmentId, order.getOrderNumber());
        return ShipmentResponse.from(shipment);
    }

    @Transactional(readOnly = true)
    public List<ShipmentResponse> getShipmentsForOrder(UUID orderId, User user) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        boolean isAdmin = user.getRole() == Role.ADMIN;
        boolean isCustomer = order.getCustomer().getId().equals(user.getId());
        boolean isParticipatingSeller = user.getRole() == Role.SELLER &&
                sellerRepository.findByUserId(user.getId())
                        .map(seller -> order.getItems().stream().anyMatch(i -> i.getSeller().getId().equals(seller.getId())))
                        .orElse(false);

        if (!isAdmin && !isCustomer && !isParticipatingSeller) {
            throw new UnauthorizedException("You are not authorized to view shipments for this order");
        }

        return shipmentRepository.findByOrderId(orderId).stream()
                .map(ShipmentResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ShipmentResponse> getSellerShipments(User sellerUser) {
        if (sellerUser.getRole() == Role.ADMIN) {
            return shipmentRepository.findAll().stream()
                    .map(ShipmentResponse::from)
                    .toList();
        }
        Seller seller = sellerRepository.findByUserId(sellerUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Seller profile not found for user: " + sellerUser.getId()));
        return shipmentRepository.findBySellerId(seller.getId()).stream()
                .map(ShipmentResponse::from)
                .toList();
    }
}
