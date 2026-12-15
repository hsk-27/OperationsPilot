package com.operationspilot.approval.repository;

import com.operationspilot.approval.entity.ApprovalTask;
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
public interface ApprovalTaskRepository extends JpaRepository<ApprovalTask, UUID> {
    Page<ApprovalTask> findByOrganizationIdAndStatus(UUID organizationId, ApprovalTask.Status status, Pageable pageable);
    List<ApprovalTask> findByInvoiceId(UUID invoiceId);
    Optional<ApprovalTask> findByIdAndOrganizationId(UUID id, UUID organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ApprovalTask t WHERE t.id = :id AND t.organizationId = :organizationId")
    Optional<ApprovalTask> findByIdAndOrganizationIdWithLock(@Param("id") UUID id, @Param("organizationId") UUID organizationId);

    Optional<ApprovalTask> findByWorkflowExecutionIdAndStatus(UUID workflowExecutionId, ApprovalTask.Status status);
    long countByOrganizationIdAndStatus(UUID organizationId, ApprovalTask.Status status);
}
