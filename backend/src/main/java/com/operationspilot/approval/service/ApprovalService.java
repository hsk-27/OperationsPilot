package com.operationspilot.approval.service;

import com.operationspilot.approval.dto.ApprovalDecisionRequest;
import com.operationspilot.approval.dto.ApprovalTaskDto;
import com.operationspilot.approval.entity.ApprovalDecision;
import com.operationspilot.approval.entity.ApprovalTask;
import com.operationspilot.approval.entity.DecisionType;
import com.operationspilot.approval.repository.ApprovalDecisionRepository;
import com.operationspilot.approval.repository.ApprovalTaskRepository;
import com.operationspilot.audit.service.AuditService;
import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.response.PagedResponse;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.invoice.dto.InvoiceDto;
import com.operationspilot.invoice.entity.ApprovalStatus;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.service.WorkflowEngineService;
import com.operationspilot.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class ApprovalService {

    private final ApprovalTaskRepository taskRepository;
    private final ApprovalDecisionRepository decisionRepository;
    private final InvoiceRepository invoiceRepository;
    private final UserRepository userRepository;
    private final com.operationspilot.supplier.repository.SupplierRepository supplierRepository;
    private final com.operationspilot.purchaseorder.repository.PurchaseOrderRepository purchaseOrderRepository;
    private final WorkflowEngineService workflowEngineService;
    private final AuditService auditService;
    private final NotificationService notificationService;

    @Autowired
    public ApprovalService(
            ApprovalTaskRepository taskRepository,
            ApprovalDecisionRepository decisionRepository,
            InvoiceRepository invoiceRepository,
            UserRepository userRepository,
            com.operationspilot.supplier.repository.SupplierRepository supplierRepository,
            com.operationspilot.purchaseorder.repository.PurchaseOrderRepository purchaseOrderRepository,
            @Lazy WorkflowEngineService workflowEngineService,
            AuditService auditService,
            @Autowired(required = false) NotificationService notificationService) {
        this.taskRepository = taskRepository;
        this.decisionRepository = decisionRepository;
        this.invoiceRepository = invoiceRepository;
        this.userRepository = userRepository;
        this.supplierRepository = supplierRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.workflowEngineService = workflowEngineService;
        this.auditService = auditService;
        this.notificationService = notificationService;
    }

    public ApprovalService(
            ApprovalTaskRepository taskRepository,
            ApprovalDecisionRepository decisionRepository,
            InvoiceRepository invoiceRepository,
            UserRepository userRepository,
            com.operationspilot.supplier.repository.SupplierRepository supplierRepository,
            com.operationspilot.purchaseorder.repository.PurchaseOrderRepository purchaseOrderRepository,
            WorkflowEngineService workflowEngineService,
            AuditService auditService) {
        this(taskRepository, decisionRepository, invoiceRepository, userRepository, supplierRepository, purchaseOrderRepository, workflowEngineService, auditService, null);
    }

    private InvoiceDto enrichInvoiceDto(Invoice inv, UUID orgId) {
        if (inv == null) return null;
        InvoiceDto dto = InvoiceDto.from(inv);
        if (inv.getSupplierId() != null) {
            supplierRepository.findByIdAndOrganizationId(inv.getSupplierId(), orgId)
                    .ifPresent(s -> dto.setSupplierName(s.getName()));
        }
        if (inv.getPurchaseOrderId() != null) {
            purchaseOrderRepository.findByIdAndOrganizationId(inv.getPurchaseOrderId(), orgId)
                    .ifPresent(po -> dto.setPurchaseOrderNumber(po.getPurchaseOrderNumber()));
        }
        return dto;
    }

    @Transactional(readOnly = true)
    public PagedResponse<ApprovalTaskDto> getInbox(Pageable pageable) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Page<ApprovalTask> page = taskRepository.findByOrganizationIdAndStatus(orgId, ApprovalTask.Status.PENDING, pageable);
        return PagedResponse.from(page.map(task -> {
            Invoice inv = invoiceRepository.findById(task.getInvoiceId()).orElse(null);
            return ApprovalTaskDto.from(task, enrichInvoiceDto(inv, orgId));
        }));
    }

    @Transactional(readOnly = true)
    public ApprovalTaskDto getTask(UUID taskId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        ApprovalTask task = taskRepository.findByIdAndOrganizationId(taskId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalTask", taskId));

        Invoice inv = invoiceRepository.findById(task.getInvoiceId()).orElse(null);
        return ApprovalTaskDto.from(task, enrichInvoiceDto(inv, orgId));
    }

    @Transactional
    public ApprovalDecision decide(UUID taskId, UUID actorUserId, ApprovalDecisionRequest request) {
        UUID orgId = TenantContext.requireCurrentTenant();
        ApprovalTask task = loadLockedApprovalTask(taskId, orgId);

        if (task.getStatus() != ApprovalTask.Status.PENDING) {
            throw new ApiException("Approval task is no longer pending (current: " + task.getStatus() + ")",
                    HttpStatus.CONFLICT, "TASK_ALREADY_DECIDED");
        }

        Invoice invoice = invoiceRepository.findById(task.getInvoiceId())
                .orElseThrow(() -> new ResourceNotFoundException("Invoice", task.getInvoiceId()));

        User actor = userRepository.findById(actorUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User", actorUserId));

        // Persist decision
        ApprovalDecision decision = new ApprovalDecision(
                task.getId(),
                actor.getId(),
                request.getDecision(),
                request.getComments(),
                "{\"approvalStatus\":\"" + invoice.getApprovalStatus() + "\"}",
                "{\"approvalStatus\":\"" + request.getDecision() + "\"}"
        );
        decision = decisionRepository.save(decision);

        // Mark task decided
        task.setStatus(ApprovalTask.Status.DECIDED);
        taskRepository.save(task);

        // Update invoice state
        if (request.getDecision() == DecisionType.APPROVED) {
            invoice.setApprovalStatus(ApprovalStatus.APPROVED);
            invoice.setProcessingStatus(ProcessingStatus.APPROVED);
        } else if (request.getDecision() == DecisionType.REJECTED) {
            invoice.setApprovalStatus(ApprovalStatus.REJECTED);
            invoice.setProcessingStatus(ProcessingStatus.REJECTED);
        } else if (request.getDecision() == DecisionType.CHANGES_REQUESTED) {
            invoice.setApprovalStatus(ApprovalStatus.CHANGES_REQUESTED);
            invoice.setProcessingStatus(ProcessingStatus.NEEDS_REVIEW);
        }
        invoiceRepository.save(invoice);

        // Record audit log
        auditService.recordEvent(
                actor.getId(),
                "USER",
                "APPROVAL_DECISION_" + request.getDecision().name(),
                "INVOICE",
                invoice.getId().toString(),
                "PENDING",
                request.getDecision().name()
        );

        // If APPROVED, resume workflow execution to continue to EXPORT!
        if (request.getDecision() == DecisionType.APPROVED && task.getWorkflowExecutionId() != null) {
            workflowEngineService.resumeWorkflowAfterApproval(task.getWorkflowExecutionId());
        } else if (request.getDecision() == DecisionType.REJECTED && task.getWorkflowExecutionId() != null) {
            workflowEngineService.cancelWorkflowExecution(task.getWorkflowExecutionId(), "REJECTED_BY_APPROVER: " + request.getComments());
        } else if (request.getDecision() == DecisionType.CHANGES_REQUESTED && task.getWorkflowExecutionId() != null) {
            workflowEngineService.cancelWorkflowExecution(task.getWorkflowExecutionId(), "CHANGES_REQUESTED: " + request.getComments());
        }

        return decision;
    }

    @Transactional
    public ApprovalTaskDto escalate(UUID taskId, UUID actorUserId, String reason) {
        UUID orgId = TenantContext.requireCurrentTenant();
        ApprovalTask task = loadLockedApprovalTask(taskId, orgId);

        if (task.getStatus() != ApprovalTask.Status.PENDING) {
            throw new ApiException("Cannot escalate non-pending task (status: " + task.getStatus() + ")",
                    HttpStatus.CONFLICT, "TASK_NOT_PENDING");
        }

        String oldRole = task.getAssignedRole();
        String newRole = "OWNER";
        if ("OWNER".equalsIgnoreCase(oldRole)) {
            throw new ApiException("Approval task is already escalated to OWNER",
                    HttpStatus.CONFLICT, "ALREADY_ESCALATED");
        }
        task.setAssignedRole(newRole);
        task.setUpdatedAt(Instant.now());
        task = taskRepository.save(task);

        auditService.recordEvent(
                actorUserId,
                "USER",
                "APPROVAL_ESCALATED",
                "APPROVAL_TASK",
                task.getId().toString(),
                oldRole,
                newRole + (reason != null && !reason.isBlank() ? " (" + reason.trim() + ")" : "")
        );

        if (notificationService != null) {
            try {
                notificationService.sendNotification(
                        orgId,
                        null,
                        "Approval Task Escalated",
                        "Approval task for invoice #" + task.getInvoiceId() + " was escalated to " + newRole + ". Reason: " + (reason != null && !reason.isBlank() ? reason : "Requires management review"),
                        com.operationspilot.notification.entity.NotificationType.APPROVAL_REQUIRED,
                        "/approvals"
                );
            } catch (Exception ignored) {}
        }

        Invoice inv = invoiceRepository.findById(task.getInvoiceId()).orElse(null);
        return ApprovalTaskDto.from(task, enrichInvoiceDto(inv, orgId));
    }

    private ApprovalTask loadLockedApprovalTask(UUID taskId, UUID orgId) {
        var locked = taskRepository.findByIdAndOrganizationIdWithLock(taskId, orgId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        return taskRepository.findByIdAndOrganizationId(taskId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalTask", taskId));
    }
}
