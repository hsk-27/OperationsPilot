package com.operationspilot.purchaseorder.repository;

import com.operationspilot.purchaseorder.entity.PurchaseOrder;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {
    Page<PurchaseOrder> findByOrganizationId(UUID organizationId, Pageable pageable);
    Optional<PurchaseOrder> findByIdAndOrganizationId(UUID id, UUID organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT po FROM PurchaseOrder po WHERE po.id = :id AND po.organizationId = :organizationId")
    Optional<PurchaseOrder> findByIdAndOrganizationIdWithLock(@Param("id") UUID id, @Param("organizationId") UUID organizationId);

    Optional<PurchaseOrder> findByOrganizationIdAndPurchaseOrderNumber(UUID organizationId, String purchaseOrderNumber);
    boolean existsByOrganizationIdAndPurchaseOrderNumber(UUID organizationId, String purchaseOrderNumber);
}
