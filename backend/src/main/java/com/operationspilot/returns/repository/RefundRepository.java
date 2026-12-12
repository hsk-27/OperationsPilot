package com.operationspilot.returns.repository;

import com.operationspilot.returns.domain.Refund;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.UUID;

@Repository
public interface RefundRepository extends JpaRepository<Refund, UUID> {
    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM Refund r WHERE r.order.id = :orderId AND r.status = 'COMPLETED'")
    BigDecimal calculateTotalRefundedAmount(@Param("orderId") UUID orderId);

    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM Refund r WHERE r.returnRequest.id = :returnRequestId AND r.status = 'COMPLETED'")
    BigDecimal calculateTotalRefundedAmountForReturn(@Param("returnRequestId") UUID returnRequestId);

    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM Refund r WHERE r.order.id = :orderId AND r.returnRequest IS NULL AND r.status = 'COMPLETED'")
    BigDecimal calculateUnallocatedRefundedAmount(@Param("orderId") UUID orderId);
}
