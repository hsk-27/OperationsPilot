package com.operationspilot.workflow.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.operationspilot.approval.entity.ApprovalTask;
import com.operationspilot.approval.repository.ApprovalTaskRepository;
import com.operationspilot.audit.service.AuditService;
import com.operationspilot.invoice.entity.ApprovalStatus;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.model.NodeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class ApprovalNodeExecutor implements WorkflowNodeExecutor {

    private final ApprovalTaskRepository approvalTaskRepository;
    private final InvoiceRepository invoiceRepository;
    private AuditService auditService;

    public ApprovalNodeExecutor(ApprovalTaskRepository approvalTaskRepository, InvoiceRepository invoiceRepository) {
        this.approvalTaskRepository = approvalTaskRepository;
        this.invoiceRepository = invoiceRepository;
    }

    @Autowired(required = false)
    public void setAuditService(AuditService auditService) {
        this.auditService = auditService;
    }

    @Override
    public NodeType supportedType() {
        return NodeType.APPROVAL;
    }

    @Override
    public NodeExecutionResult execute(NodeExecutionContext context, JsonNode configuration) {
        Invoice invoice = invoiceRepository.findById(context.getInvoiceId())
                .orElseThrow(() -> new IllegalArgumentException("Invoice not found: " + context.getInvoiceId()));

        if (configuration != null && configuration.path("autoApprove").asBoolean(false)) {
            String previousStatus = invoice.getApprovalStatus() != null ? invoice.getApprovalStatus().name() : "NOT_REQUIRED";
            invoice.setApprovalStatus(ApprovalStatus.APPROVED);
            invoice.setProcessingStatus(ProcessingStatus.APPROVED);
            invoiceRepository.save(invoice);
            if (auditService != null) {
                auditService.recordSystemEvent(
                        context.getOrganizationId(),
                        "APPROVAL_AUTO_APPROVED",
                        "INVOICE",
                        invoice.getId().toString(),
                        previousStatus,
                        "APPROVED"
                );
            }
            return NodeExecutionResult.completed("{\"approvalStatus\":\"APPROVED\",\"mode\":\"AUTOMATIC\"}");
        }

        String role = "APPROVER";
        if (configuration != null) {
            if (configuration.has("approverRole") && !configuration.get("approverRole").asText("").isBlank()) {
                role = configuration.get("approverRole").asText("APPROVER");
            } else if (configuration.has("assignedRole") && !configuration.get("assignedRole").asText("").isBlank()) {
                role = configuration.get("assignedRole").asText("APPROVER");
            }
        }

        long deadlineHours = 7L * 24L;
        if (configuration != null && configuration.has("deadlineHours") && configuration.get("deadlineHours").asLong(0) > 0) {
            deadlineHours = configuration.get("deadlineHours").asLong();
        }

        UUID assignedUser = null;
        if (configuration != null && configuration.has("assignedUserId")) {
            try {
                assignedUser = UUID.fromString(configuration.get("assignedUserId").asText());
            } catch (Exception ignored) {}
        }

        final String targetRole = role;
        final UUID targetUser = assignedUser;
        final long effectiveDeadlineHours = deadlineHours;
        var existingOpt = approvalTaskRepository
                .findByWorkflowExecutionIdAndStatus(context.getWorkflowExecutionId(), ApprovalTask.Status.PENDING);
        ApprovalTask task = (existingOpt != null ? existingOpt : java.util.Optional.<ApprovalTask>empty())
                .orElseGet(() -> {
                    ApprovalTask newTask = new ApprovalTask(
                            context.getOrganizationId(),
                            context.getWorkflowExecutionId(),
                            null,
                            invoice.getId(),
                            targetUser,
                            targetRole
                    );
                    newTask.setDecisionDeadline(Instant.now().plusSeconds(effectiveDeadlineHours * 3600));
                    return approvalTaskRepository.save(newTask);
                });

        invoice.setApprovalStatus(ApprovalStatus.PENDING);
        invoice.setProcessingStatus(ProcessingStatus.PENDING_APPROVAL);
        invoiceRepository.save(invoice);

        String snapshot = String.format("{\"approvalTaskId\":\"%s\",\"assignedRole\":\"%s\",\"status\":\"WAITING_APPROVAL\"}",
                task.getId(), role);

        return NodeExecutionResult.waitingApproval(snapshot);
    }
}
