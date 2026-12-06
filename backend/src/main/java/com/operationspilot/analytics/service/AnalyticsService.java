package com.operationspilot.analytics.service;

import com.operationspilot.ai.repository.AiInvocationRepository;
import com.operationspilot.ai.service.AiExtractionService;
import com.operationspilot.analytics.dto.OverviewAnalyticsDto;
import com.operationspilot.approval.entity.ApprovalTask;
import com.operationspilot.approval.repository.ApprovalTaskRepository;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.export.repository.ExportRecordRepository;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.entity.WorkflowExecution;
import com.operationspilot.workflow.repository.WorkflowExecutionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalyticsService {

    private final InvoiceRepository invoiceRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final WorkflowExecutionRepository executionRepository;
    private final AiInvocationRepository aiInvocationRepository;
    private final ExportRecordRepository exportRecordRepository;
    private AiExtractionService aiExtractionService;
    private EntityManager entityManager;

    @Autowired
    public AnalyticsService(
            InvoiceRepository invoiceRepository,
            ApprovalTaskRepository approvalTaskRepository,
            WorkflowExecutionRepository executionRepository,
            AiInvocationRepository aiInvocationRepository,
            ExportRecordRepository exportRecordRepository) {
        this.invoiceRepository = invoiceRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.executionRepository = executionRepository;
        this.aiInvocationRepository = aiInvocationRepository;
        this.exportRecordRepository = exportRecordRepository;
    }

    @Autowired(required = false)
    public void setAiExtractionService(AiExtractionService aiExtractionService) {
        this.aiExtractionService = aiExtractionService;
    }

    @PersistenceContext
    public void setEntityManager(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public OverviewAnalyticsDto getOverview() {
        UUID orgId = TenantContext.requireCurrentTenant();
        OverviewAnalyticsDto dto = new OverviewAnalyticsDto();

        long totalInv = invoiceRepository.countByOrganizationId(orgId);
        long reviewInv = invoiceRepository.countByOrganizationIdAndProcessingStatus(orgId, ProcessingStatus.NEEDS_REVIEW);
        long approvedInv = invoiceRepository.countByOrganizationIdAndProcessingStatus(orgId, ProcessingStatus.APPROVED);
        long rejectedInv = invoiceRepository.countByOrganizationIdAndProcessingStatus(orgId, ProcessingStatus.REJECTED);
        long exportedInv = invoiceRepository.countByOrganizationIdAndProcessingStatus(orgId, ProcessingStatus.EXPORTED);
        long pendingApprovals = approvalTaskRepository.countByOrganizationIdAndStatus(orgId, ApprovalTask.Status.PENDING);

        long totalExec = executionRepository.countByOrganizationId(orgId);
        long failedExec = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.FAILED);
        long completedExec = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.COMPLETED);

        double successRate = totalExec > 0 ? ((double) completedExec / totalExec) * 100.0 : 0.0;

        dto.setTotalInvoices(totalInv);
        dto.setInvoicesPendingReview(reviewInv);
        dto.setPendingApprovals(pendingApprovals);
        dto.setApprovedInvoices(approvedInv);
        dto.setRejectedInvoices(rejectedInv);
        dto.setExportedInvoices(exportedInv);
        dto.setWorkflowSuccessRate(Math.round(successRate * 10.0) / 10.0);
        dto.setFailedExecutions(failedExec);
        dto.setAvgProcessingTimeSec(computeAverageExecutionCycleSec(orgId));

        // AI telemetry
        Long inTokens = aiInvocationRepository.getTotalInputTokens(orgId);
        Long outTokens = aiInvocationRepository.getTotalOutputTokens(orgId);
        long totalTokens = (inTokens != null ? inTokens : 0L) + (outTokens != null ? outTokens : 0L);
        BigDecimal cost = aiInvocationRepository.getTotalEstimatedCost(orgId);
        Double avgLat = aiInvocationRepository.getAverageLatency(orgId);

        dto.setTotalAiTokens(totalTokens);
        dto.setEstimatedAiCost(cost != null ? cost : BigDecimal.ZERO);
        dto.setAvgAiLatencyMs(avgLat != null ? Math.round(avgLat) : 0.0);

        return dto;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getInvoiceBreakdown() {
        UUID orgId = TenantContext.requireCurrentTenant();
        Map<String, Object> map = new HashMap<>();
        for (ProcessingStatus s : ProcessingStatus.values()) {
            map.put(s.name(), invoiceRepository.countByOrganizationIdAndProcessingStatus(orgId, s));
        }
        return map;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getWorkflowAnalytics() {
        UUID orgId = TenantContext.requireCurrentTenant();
        long total = executionRepository.countByOrganizationId(orgId);
        long completed = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.COMPLETED);
        long failed = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.FAILED);
        long running = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.RUNNING);
        long waiting = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.WAITING_APPROVAL);
        long cancelled = executionRepository.countByOrganizationIdAndStatus(orgId, WorkflowExecution.Status.CANCELLED);

        double successRate = total > 0 ? ((double) completed / total) * 100.0 : 0.0;

        Map<String, Object> map = new HashMap<>();
        map.put("totalExecutions", total);
        map.put("completedExecutions", completed);
        map.put("failedExecutions", failed);
        map.put("runningExecutions", running);
        map.put("waitingApprovalExecutions", waiting);
        map.put("cancelledExecutions", cancelled);
        map.put("successRatePercent", Math.round(successRate * 10.0) / 10.0);
        map.put("averageCycleTimeSec", computeAverageExecutionCycleSec(orgId));
        return map;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAiUsageAnalytics() {
        UUID orgId = TenantContext.requireCurrentTenant();
        long totalInvocations = aiInvocationRepository.countByOrganizationId(orgId);
        Double avgLatency = aiInvocationRepository.getAverageLatency(orgId);
        Long inputTokens = aiInvocationRepository.getTotalInputTokens(orgId);
        Long outputTokens = aiInvocationRepository.getTotalOutputTokens(orgId);
        BigDecimal totalCost = aiInvocationRepository.getTotalEstimatedCost(orgId);

        String activeProvider = aiExtractionService != null
                ? aiExtractionService.getActiveProviderMetadata().getName()
                : "CONFIGURED_PROVIDER";

        Map<String, Object> map = new HashMap<>();
        map.put("totalInvocations", totalInvocations);
        map.put("averageLatencyMs", avgLatency != null ? Math.round(avgLatency) : 0.0);
        map.put("inputTokens", inputTokens != null ? inputTokens : 0L);
        map.put("outputTokens", outputTokens != null ? outputTokens : 0L);
        map.put("totalTokens", (inputTokens != null ? inputTokens : 0L) + (outputTokens != null ? outputTokens : 0L));
        map.put("estimatedCostUsd", totalCost != null ? totalCost : BigDecimal.ZERO);
        map.put("provider", activeProvider);
        return map;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getApprovalAnalytics() {
        UUID orgId = TenantContext.requireCurrentTenant();
        long pending = approvalTaskRepository.countByOrganizationIdAndStatus(orgId, ApprovalTask.Status.PENDING);
        long decided = approvalTaskRepository.countByOrganizationIdAndStatus(orgId, ApprovalTask.Status.DECIDED);
        long cancelled = approvalTaskRepository.countByOrganizationIdAndStatus(orgId, ApprovalTask.Status.CANCELLED);

        long approvedInvoices = invoiceRepository.countByOrganizationIdAndApprovalStatus(orgId, com.operationspilot.invoice.entity.ApprovalStatus.APPROVED);
        long rejectedInvoices = invoiceRepository.countByOrganizationIdAndApprovalStatus(orgId, com.operationspilot.invoice.entity.ApprovalStatus.REJECTED);
        long changesRequested = invoiceRepository.countByOrganizationIdAndApprovalStatus(orgId, com.operationspilot.invoice.entity.ApprovalStatus.CHANGES_REQUESTED);

        Map<String, Object> map = new HashMap<>();
        map.put("pendingTasks", pending);
        map.put("decidedTasks", decided);
        map.put("cancelledTasks", cancelled);
        map.put("approvedInvoices", approvedInvoices);
        map.put("rejectedInvoices", rejectedInvoices);
        map.put("changesRequestedInvoices", changesRequested);
        map.put("averageDecisionTimeHours", computeAverageDecisionTimeHours(orgId));
        return map;
    }

    private double computeAverageExecutionCycleSec(UUID orgId) {
        if (entityManager == null) {
            return 0.0;
        }
        try {
            List<Object[]> rows = entityManager.createQuery(
                            "SELECT w.startedAt, w.completedAt FROM WorkflowExecution w " +
                                    "WHERE w.organizationId = :orgId AND w.startedAt IS NOT NULL AND w.completedAt IS NOT NULL",
                            Object[].class)
                    .setParameter("orgId", orgId)
                    .getResultList();
            if (rows.isEmpty()) {
                return 0.0;
            }
            double totalSeconds = 0.0;
            int validCount = 0;
            for (Object[] row : rows) {
                Instant started = (Instant) row[0];
                Instant completed = (Instant) row[1];
                long ms = Math.max(0L, Duration.between(started, completed).toMillis());
                totalSeconds += (ms / 1000.0);
                validCount++;
            }
            if (validCount == 0) {
                return 0.0;
            }
            return Math.round((totalSeconds / validCount) * 10.0) / 10.0;
        } catch (Exception ex) {
            return 0.0;
        }
    }

    private double computeAverageDecisionTimeHours(UUID orgId) {
        if (entityManager == null) {
            return 0.0;
        }
        try {
            List<Object[]> rows = entityManager.createQuery(
                            "SELECT t.createdAt, d.createdAt FROM ApprovalDecision d, ApprovalTask t " +
                                    "WHERE d.approvalTaskId = t.id AND t.organizationId = :orgId " +
                                    "AND t.createdAt IS NOT NULL AND d.createdAt IS NOT NULL",
                            Object[].class)
                    .setParameter("orgId", orgId)
                    .getResultList();
            if (rows.isEmpty()) {
                return 0.0;
            }
            double totalHours = 0.0;
            int validCount = 0;
            for (Object[] row : rows) {
                Instant taskCreated = (Instant) row[0];
                Instant decidedAt = (Instant) row[1];
                long minutes = Math.max(0L, Duration.between(taskCreated, decidedAt).toMinutes());
                totalHours += (minutes / 60.0);
                validCount++;
            }
            if (validCount == 0) {
                return 0.0;
            }
            return Math.round((totalHours / validCount) * 10.0) / 10.0;
        } catch (Exception ex) {
            return 0.0;
        }
    }
}
