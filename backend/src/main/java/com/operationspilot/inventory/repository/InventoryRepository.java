package com.operationspilot.inventory.repository;

import com.operationspilot.inventory.domain.Inventory;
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
public interface InventoryRepository extends JpaRepository<Inventory, UUID> {

    Optional<Inventory> findBySku(String sku);

    Optional<Inventory> findBySkuAndSellerId(String sku, UUID sellerId);

    Optional<Inventory> findByProductId(UUID productId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i WHERE i.sku = :sku")
    Optional<Inventory> findBySkuWithLock(@Param("sku") String sku);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i WHERE i.sku = :sku AND i.seller.id = :sellerId")
    Optional<Inventory> findBySkuAndSellerIdWithLock(@Param("sku") String sku, @Param("sellerId") UUID sellerId);

    /**
     * Locks inventory rows ordered strictly ascending by SKU to guarantee deadlock prevention
     * across concurrent multi-item checkouts.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i WHERE i.sku IN :skus ORDER BY i.sku ASC")
    List<Inventory> findBySkuInOrderBySkuAscWithLock(@Param("skus") List<String> skus);

    @Query("SELECT i FROM Inventory i WHERE (i.onHand - i.reserved) <= :threshold")
    List<Inventory> findLowStock(@Param("threshold") int threshold);

    @Query("SELECT i FROM Inventory i WHERE i.seller.id = :sellerId AND (i.onHand - i.reserved) <= :threshold")
    List<Inventory> findLowStockBySellerId(@Param("sellerId") UUID sellerId, @Param("threshold") int threshold);

    @Query("SELECT COUNT(i) FROM Inventory i WHERE (i.onHand - i.reserved) <= :threshold")
    long countLowStock(@Param("threshold") int threshold);

    Page<Inventory> findBySellerId(UUID sellerId, Pageable pageable);

    @Query("SELECT i FROM Inventory i JOIN i.seller s JOIN s.user u WHERE EXISTS (" +
            "SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
            "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE')")
    Page<Inventory> findByOrganizationId(@Param("organizationId") UUID organizationId, Pageable pageable);

    @Query("SELECT i FROM Inventory i JOIN i.seller s JOIN s.user u WHERE i.sku = :sku AND EXISTS (" +
            "SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
            "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE')")
    Optional<Inventory> findBySkuAndOrganizationId(@Param("sku") String sku, @Param("organizationId") UUID organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Inventory i JOIN i.seller s JOIN s.user u WHERE i.sku = :sku AND EXISTS (" +
            "SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
            "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE')")
    Optional<Inventory> findBySkuAndOrganizationIdWithLock(@Param("sku") String sku, @Param("organizationId") UUID organizationId);

    @Query("SELECT i FROM Inventory i JOIN i.seller s JOIN s.user u WHERE (i.onHand - i.reserved) <= :threshold AND EXISTS (" +
            "SELECT 1 FROM OrganizationMembership m WHERE m.organizationId = :organizationId " +
            "AND m.userId = u.id AND UPPER(m.status) = 'ACTIVE')")
    List<Inventory> findLowStockByOrganizationId(@Param("organizationId") UUID organizationId, @Param("threshold") int threshold);
}
