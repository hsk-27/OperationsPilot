package com.operationspilot.workflow.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.model.NodeType;
import org.springframework.stereotype.Component;

@Component
public class ManualReviewNodeExecutor implements WorkflowNodeExecutor {

    private final InvoiceRepository invoiceRepository;

    public ManualReviewNodeExecutor(InvoiceRepository invoiceRepository) {
        this.invoiceRepository = invoiceRepository;
    }

    @Override
    public NodeType supportedType() {
        return NodeType.MANUAL_REVIEW;
    }

    @Override
    public NodeExecutionResult execute(NodeExecutionContext context, JsonNode configuration) {
        Invoice invoice = invoiceRepository.findById(context.getInvoiceId())
                .orElseThrow(() -> new IllegalArgumentException("Invoice not found: " + context.getInvoiceId()));

        invoice.setProcessingStatus(ProcessingStatus.NEEDS_REVIEW);
        invoiceRepository.save(invoice);

        String snapshot = "{\"status\":\"NEEDS_REVIEW\",\"message\":\"Paused for AP operator manual correction or exception review\"}";
        return NodeExecutionResult.waitingApproval(snapshot);
    }
}
