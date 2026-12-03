package com.operationspilot.workflow.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.entity.ValidationStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.validation.dto.ValidationResult;
import com.operationspilot.validation.service.DeterministicValidationService;
import com.operationspilot.workflow.model.NodeType;
import org.springframework.stereotype.Component;

@Component
public class ValidateInvoiceNodeExecutor implements WorkflowNodeExecutor {

    private final InvoiceRepository invoiceRepository;
    private final DeterministicValidationService validationService;
    private final ObjectMapper objectMapper;

    public ValidateInvoiceNodeExecutor(
            InvoiceRepository invoiceRepository,
            DeterministicValidationService validationService,
            ObjectMapper objectMapper) {
        this.invoiceRepository = invoiceRepository;
        this.validationService = validationService;
        this.objectMapper = objectMapper;
    }

    @Override
    public NodeType supportedType() {
        return NodeType.VALIDATE_INVOICE;
    }

    @Override
    public NodeExecutionResult execute(NodeExecutionContext context, JsonNode configuration) {
        try {
            Invoice invoice = invoiceRepository.findById(context.getInvoiceId())
                    .orElseThrow(() -> new IllegalArgumentException("Invoice not found: " + context.getInvoiceId()));

            invoice.setProcessingStatus(ProcessingStatus.VALIDATING);
            ValidationResult result = validationService.validateInvoice(invoice);

            invoice.setValidationStatus(result.getOverallStatus());
            invoiceRepository.save(invoice);

            String resultJson = objectMapper.writeValueAsString(result);
            context.getContextData().put("validationResult", result);
            context.getContextData().put("validationStatus", result.getOverallStatus().name());

            return NodeExecutionResult.completed(resultJson);

        } catch (Exception ex) {
            return NodeExecutionResult.failed("Deterministic validation failed: " + ex.getMessage());
        }
    }
}
