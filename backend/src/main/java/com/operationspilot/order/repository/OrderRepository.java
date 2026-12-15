package com.operationspilot.order.repository;

import com.operationspilot.order.domain.Order;
import com.operationspilot.order.domain.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdWithLock(@Param("id") UUID id);

    Optional<Order> findByOrderNumber(String orderNumber);
    Page<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);
    Page<Order> findAllByOrderByCreatedAtDesc(Pageable pageable);

    @Query(value = "SELECT DISTINCT o FROM Order o JOIN o.items i WHERE i.seller.id = :sellerId ORDER BY o.createdAt DESC",
            countQuery = "SELECT COUNT(DISTINCT o) FROM Order o JOIN o.items i WHERE i.seller.id = :sellerId")
    Page<Order> findOrdersContainingSeller(@Param("sellerId") UUID sellerId, Pageable pageable);

    @Query(value = "SELECT DISTINCT o FROM Order o JOIN o.items i JOIN i.seller s JOIN s.user u " +
            "WHERE EXISTS (SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
            "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE') " +
            "ORDER BY o.createdAt DESC",
            countQuery = "SELECT COUNT(DISTINCT o) FROM Order o JOIN o.items i JOIN i.seller s JOIN s.user u " +
                    "WHERE EXISTS (SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
                    "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE')")
    Page<Order> findOrdersContainingOrganization(@Param("organizationId") UUID organizationId, Pageable pageable);

    Page<Order> findByStatusOrderByCreatedAtDesc(OrderStatus status, Pageable pageable);

    @Query("SELECT o.status, COUNT(o) FROM Order o GROUP BY o.status")
    List<Object[]> countOrdersByStatusGrouped();
}
