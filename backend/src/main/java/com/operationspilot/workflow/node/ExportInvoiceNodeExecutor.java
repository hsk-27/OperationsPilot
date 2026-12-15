package com.operationspilot.workflow.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.operationspilot.export.entity.ExportRecord;
import com.operationspilot.export.service.InvoiceExportService;
import com.operationspilot.invoice.entity.ApprovalStatus;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.model.NodeType;
import org.springframework.stereotype.Component;

@Component
public class ExportInvoiceNodeExecutor implements WorkflowNodeExecutor {

    private final InvoiceExportService exportService;
    private final InvoiceRepository invoiceRepository;

    public ExportInvoiceNodeExecutor(InvoiceExportService exportService, InvoiceRepository invoiceRepository) {
        this.exportService = exportService;
        this.invoiceRepository = invoiceRepository;
    }

    @Override
    public NodeType supportedType() {
        return NodeType.EXPORT_INVOICE;
    }

    @Override
    public NodeExecutionResult execute(NodeExecutionContext context, JsonNode configuration) {
        Invoice invoice = invoiceRepository.findById(context.getInvoiceId())
                .orElseThrow(() -> new IllegalArgumentException("Invoice not found: " + context.getInvoiceId()));

        if (invoice.getApprovalStatus() != ApprovalStatus.APPROVED) {
            return NodeExecutionResult.failed("Cannot export unapproved invoice (status: " + invoice.getApprovalStatus() + ")");
        }

        String format = configuration != null && configuration.has("format")
                ? configuration.get("format").asText("CSV")
                : "CSV";
        String destination = configuration != null && configuration.has("destination")
                && !configuration.get("destination").asText("").isBlank()
                ? configuration.get("destination").asText("ERP_SIMULATOR")
                : "ERP_SIMULATOR";

        ExportRecord record = exportService.exportInvoice(invoice.getId(), format, destination);
        if (!"COMPLETED".equalsIgnoreCase(record.getStatus())) {
            String err = record.getErrorMessage() != null ? record.getErrorMessage() : "Export finished with status " + record.getStatus();
            return NodeExecutionResult.failed("Export failed: " + err);
        }
        String snapshot = String.format("{\"exportId\":\"%s\",\"format\":\"%s\",\"status\":\"%s\"}",
                record.getId(), record.getExportFormat(), record.getStatus());

        return NodeExecutionResult.completed(snapshot);
    }
}
