package com.operationspilot.returns.repository;

import com.operationspilot.returns.domain.ReturnRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ReturnRequestRepository extends JpaRepository<ReturnRequest, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ReturnRequest r WHERE r.id = :id")
    java.util.Optional<ReturnRequest> findByIdForUpdate(@Param("id") UUID id);

    List<ReturnRequest> findByOrderId(UUID orderId);
    List<ReturnRequest> findByCustomerId(UUID customerId);
    List<ReturnRequest> findBySellerId(UUID sellerId);
}
