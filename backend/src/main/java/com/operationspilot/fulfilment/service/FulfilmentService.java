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
import java.util.stream.Collectors;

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

        Order order = orderRepository.findByIdWithLock(request.orderId())
                .or(() -> orderRepository.findById(request.orderId()))
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + request.orderId()));

        // Enforce that order is paid and eligible for shipment
        if (order.getStatus() != OrderStatus.CONFIRMED && order.getStatus() != OrderStatus.PROCESSING
                && order.getStatus() != OrderStatus.SHIPPED) {
            throw new BusinessRuleViolationException(
                    "Order cannot be fulfilled in status " + order.getStatus() + ". Must be CONFIRMED, PROCESSING, or SHIPPED.");
        }

        if (order.getItems() == null || order.getItems().isEmpty()) {
            throw new BusinessRuleViolationException("Order has no items to fulfill");
        }

        List<Seller> participatingSellers = order.getItems().stream()
                .map(com.operationspilot.order.domain.OrderItem::getSeller)
                .collect(Collectors.toMap(Seller::getId, s -> s, (first, ignored) -> first))
                .values().stream().toList();

        Seller seller;
        if (sellerUser.getRole() == Role.ADMIN) {
            if (request.sellerId() != null) {
                seller = participatingSellers.stream()
                        .filter(candidate -> candidate.getId().equals(request.sellerId()))
                        .findFirst()
                        .orElseThrow(() -> new BusinessRuleViolationException("Selected seller has no items in this order"));
            } else {
                seller = participatingSellers.stream()
                        .filter(candidate -> !shipmentRepository.existsByOrderIdAndSellerId(order.getId(), candidate.getId()))
                        .findFirst()
                        .orElseThrow(() -> new BusinessRuleViolationException("Every seller in this order already has a shipment"));
            }
        } else {
            seller = directSeller;
            boolean sellerIsParticipant = order.getItems().stream()
                    .anyMatch(item -> item.getSeller().getId().equals(seller.getId()));
            if (!sellerIsParticipant) {
                throw new UnauthorizedException("You have no items in this order to fulfill");
            }
        }

        if (shipmentRepository.existsByOrderIdAndSellerId(order.getId(), seller.getId())) {
            throw new BusinessRuleViolationException("This seller already has a shipment for the order");
        }

        Shipment shipment = new Shipment(
                UUID.randomUUID(),
                order,
                seller,
                request.carrier().trim(),
                request.trackingNumber().trim()
        );
        shipment = shipmentRepository.save(shipment);

        // Keep the order SHIPPED while each participating seller dispatches their own parcel.
        if (order.getStatus() != OrderStatus.SHIPPED) {
            order.transitionTo(OrderStatus.SHIPPED);
            orderRepository.save(order);
        }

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

        Order order = orderRepository.findByIdWithLock(shipment.getOrder().getId()).orElse(shipment.getOrder());

        if (user.getRole() != Role.ADMIN
                && !shipment.getSeller().getUser().getId().equals(user.getId())) {
            throw new UnauthorizedException("You are not authorized to confirm delivery for another seller's shipment");
        }

        if (shipment.getStatus() == com.operationspilot.fulfilment.domain.ShipmentStatus.DELIVERED) {
            return ShipmentResponse.from(shipment);
        }

        shipment.markDelivered();
        shipmentRepository.save(shipment);

        List<UUID> participatingSellerIds = order.getItems().stream()
                .map(item -> item.getSeller().getId())
                .distinct()
                .toList();
        Map<UUID, com.operationspilot.fulfilment.domain.ShipmentStatus> shipmentStatuses = shipmentRepository.findByOrderId(order.getId()).stream()
                .collect(Collectors.toMap(s -> s.getSeller().getId(), Shipment::getStatus, (first, ignored) -> first));
        boolean allSellerShipmentsDelivered = !participatingSellerIds.isEmpty()
                && participatingSellerIds.stream().allMatch(id -> shipmentStatuses.get(id) == com.operationspilot.fulfilment.domain.ShipmentStatus.DELIVERED);
        if (allSellerShipmentsDelivered && order.getStatus() != OrderStatus.DELIVERED) {
            order.transitionTo(OrderStatus.DELIVERED);
            orderRepository.save(order);
        }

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
        Seller actorSeller = user.getRole() == Role.SELLER
                ? sellerRepository.findByUserId(user.getId()).orElse(null)
                : null;
        boolean isParticipatingSeller = actorSeller != null
                && order.getItems().stream().anyMatch(i -> i.getSeller().getId().equals(actorSeller.getId()));

        if (!isAdmin && !isCustomer && !isParticipatingSeller) {
            throw new UnauthorizedException("You are not authorized to view shipments for this order");
        }

        return shipmentRepository.findByOrderId(orderId).stream()
                .filter(shipment -> actorSeller == null || shipment.getSeller().getId().equals(actorSeller.getId()))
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
