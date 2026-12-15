package com.operationspilot.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.common.config.ProdSecurityValidator;
import com.operationspilot.admin.entity.OrganizationSettings;
import com.operationspilot.admin.repository.OrganizationSettingsRepository;
import com.operationspilot.organization.entity.Organization;
import com.operationspilot.organization.repository.OrganizationRepository;
import com.operationspilot.workflow.entity.WorkflowExecution;
import com.operationspilot.workflow.entity.WorkflowNodeExecution;
import com.operationspilot.workflow.repository.WorkflowDefinitionRepository;
import com.operationspilot.workflow.repository.WorkflowExecutionRepository;
import com.operationspilot.workflow.repository.WorkflowNodeExecutionRepository;
import com.operationspilot.workflow.repository.WorkflowVersionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class OperationsPilotEndToEndScenariosTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WorkflowExecutionRepository executionRepository;

    @Autowired
    private WorkflowNodeExecutionRepository nodeExecutionRepository;

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private WorkflowVersionRepository versionRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private OrganizationSettingsRepository settingsRepository;

    @BeforeEach
    void configureDefaultWorkflowForHumanApprovalScenarios() {
        Organization organization = organizationRepository.findAll().stream()
                .filter(candidate -> "global-logistics".equals(candidate.getSlug()))
                .findFirst().orElseThrow();
        OrganizationSettings settings = settingsRepository.findByOrganizationId(organization.getId())
                .orElseGet(() -> new OrganizationSettings(organization.getId()));
        settings.setApprovalThresholdAmount(BigDecimal.ZERO);
        settings.setAutoExportApproved(true);
        settingsRepository.save(settings);
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("accessToken").asText();
    }

    private JsonNode registerAndGetAuth(Map<String, Object> body) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private byte[] buildMinimalPdf(String... lines) {
        StringBuilder ops = new StringBuilder("BT /F1 12 Tf 72 720 Td ");
        for (int i = 0; i < lines.length; i++) {
            String safeLine = lines[i].replace("(", "").replace(")", "");
            if (i > 0) {
                ops.append("0 -18 Td ");
            }
            ops.append("(").append(safeLine).append("\\n) Tj\n");
        }
        ops.append("ET");
        String content = ops.toString();
        String pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n"
                + "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n"
                + "3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj\n"
                + "4 0 obj << /Length " + content.length() + " >> stream\n"
                + content + "\nendstream endobj\n%%EOF\n";
        return pdf.getBytes(StandardCharsets.ISO_8859_1);
    }

    private String shortCode() {
        return UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private String createMatchingPurchaseOrder(String actorToken, String supplierId, String code, BigDecimal total) throws Exception {
        MvcResult poRes = mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + actorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purchaseOrderNumber", "PO-" + code,
                                "supplierId", supplierId,
                                "issueDate", LocalDate.now().toString(),
                                "currency", "USD",
                                "lines", List.of(Map.of(
                                        "description", "Standard operational goods / consulting services",
                                        "quantity", 1,
                                        "unitPrice", total,
                                        "taxRate", 0
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(poRes.getResponse().getContentAsString()).path("data").path("id").asText();
    }

    @Test
    @DisplayName("Scenario A: Happy-path AP pipeline (supplier -> PO -> PDF intake -> AI extract -> validate -> approve -> export -> audit/analytics)")
    void scenarioA_happyPathApPipeline() throws Exception {
        String ownerToken = loginAndGetToken("admin@opspilot.io", "Password123!");
        String approverToken = loginAndGetToken("approver@opspilot.io", "Password123!");
        String code = shortCode();
        String supplierName = "Precision Parts " + code;

        // 1. Create supplier
        MvcResult supRes = mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "SUP-" + code,
                                "name", supplierName,
                                "taxIdentifier", "TAX-" + code,
                                "email", "ap@" + code.toLowerCase() + ".com",
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String supplierId = objectMapper.readTree(supRes.getResponse().getContentAsString()).path("data").path("id").asText();

        // 2. Create matching Purchase Order (1000.00 + 180.00 tax = 1180.00)
        MvcResult poRes = mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purchaseOrderNumber", "PO-" + code,
                                "supplierId", supplierId,
                                "issueDate", LocalDate.now().toString(),
                                "currency", "USD",
                                "lines", List.of(Map.of(
                                        "description", "Consulting Services",
                                        "quantity", 1,
                                        "unitPrice", 1000.00,
                                        "taxRate", 18.00
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String poId = objectMapper.readTree(poRes.getResponse().getContentAsString()).path("data").path("id").asText();

        // 3. Upload PDF matching invoice metadata -> triggers workflow through AI extraction, validation, PO match, pause at APPROVAL
        byte[] pdfBytes = buildMinimalPdf(
                "Invoice Number: INV-" + code,
                "Supplier: " + supplierName,
                "Date: " + LocalDate.now(),
                "Total: 1180.00"
        );
        MockMultipartFile file = new MockMultipartFile("file", "invoice-" + code + ".pdf", "application/pdf", pdfBytes);

        MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/invoices/upload")
                        .file(file)
                        .param("purchaseOrderId", poId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.invoiceNumber").value("INV-" + code))
                .andExpect(jsonPath("$.data.processingStatus").value("PENDING_APPROVAL"))
                .andReturn();

        JsonNode invNode = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data");
        String invoiceId = invNode.path("id").asText();

        // 4. Download original PDF with JWT authentication
        mockMvc.perform(get("/api/v1/invoices/" + invoiceId + "/document")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

        // 5. Find approval task in inbox and APPROVE as APPROVER
        MvcResult inboxRes = mockMvc.perform(get("/api/v1/approvals/inbox?size=50")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode tasks = objectMapper.readTree(inboxRes.getResponse().getContentAsString()).path("data").path("content");
        String taskId = null;
        for (JsonNode t : tasks) {
            if (invoiceId.equals(t.path("invoiceId").asText())) {
                taskId = t.path("id").asText();
                break;
            }
        }
        assertThat(taskId).isNotNull();

        mockMvc.perform(post("/api/v1/approvals/" + taskId + "/decide")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "APPROVED",
                                "comments", "Verified against PO-" + code
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decision").value("APPROVED"));

        // 6. Verify invoice reached EXPORTED automatically and audit / notifications / analytics updated
        mockMvc.perform(get("/api/v1/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.data.processingStatus").value("EXPORTED"));

        mockMvc.perform(get("/api/v1/audit-events")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/v1/analytics/overview")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalInvoices").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("Scenario B: Low-confidence NEEDS_REVIEW -> manual edit -> resolve manual review -> approval -> export")
    void scenarioB_manualReviewResolutionAndResume() throws Exception {
        String operatorToken = loginAndGetToken("operator@opspilot.io", "Password123!");
        String approverToken = loginAndGetToken("approver@opspilot.io", "Password123!");
        String code = shortCode();

        // Malformed extraction fails validation (-50 total, null invoice #) -> CONDITION FALSE -> MANUAL_REVIEW pause (NEEDS_REVIEW)
        byte[] pdfBytes = buildMinimalPdf("SIMULATE_MALFORMED_OUTPUT Invoice review " + code);
        MockMultipartFile file = new MockMultipartFile("file", "review-" + code + ".pdf", "application/pdf", pdfBytes);

        MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/invoices/upload")
                        .file(file)
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processingStatus").value("NEEDS_REVIEW"))
                .andReturn();
        String invoiceId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data").path("id").asText();

        // Resolving while validation still FAILS (-50 total / missing date) rejects with 400
        mockMvc.perform(post("/api/v1/invoices/" + invoiceId + "/resolve-review")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isBadRequest());

        // Create supplier and patch invoice details so validation passes
        MvcResult supRes = mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "REV-" + code,
                                "name", "Reviewed Supplier " + code,
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String supplierId = objectMapper.readTree(supRes.getResponse().getContentAsString()).path("data").path("id").asText();
        String poId = createMatchingPurchaseOrder(operatorToken, supplierId, "REV-" + code, new BigDecimal("500.00"));

        mockMvc.perform(patch("/api/v1/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierId", supplierId,
                                "purchaseOrderId", poId,
                                "invoiceNumber", "INV-REV-FIXED-" + code,
                                "invoiceDate", LocalDate.now().toString(),
                                "dueDate", LocalDate.now().plusDays(15).toString(),
                                "currency", "USD",
                                "subtotal", 500.00,
                                "taxAmount", 0.00,
                                "totalAmount", 500.00
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.validationStatus").value("PASSED"));

        // Resolve manual review -> resumes workflow past MANUAL_REVIEW to APPROVAL
        mockMvc.perform(post("/api/v1/invoices/" + invoiceId + "/resolve-review")
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processingStatus").value("PENDING_APPROVAL"));

        // Approve and confirm EXPORTED
        MvcResult inboxRes = mockMvc.perform(get("/api/v1/approvals/inbox?size=50")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andReturn();
        String taskId = null;
        for (JsonNode t : objectMapper.readTree(inboxRes.getResponse().getContentAsString()).path("data").path("content")) {
            if (invoiceId.equals(t.path("invoiceId").asText())) {
                taskId = t.path("id").asText();
                break;
            }
        }
        assertThat(taskId).isNotNull();

        mockMvc.perform(post("/api/v1/approvals/" + taskId + "/decide")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "APPROVED", "comments", "Resolved review"))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + operatorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processingStatus").value("EXPORTED"));
    }

    @Test
    @DisplayName("Scenario C: Approver rejects invoice -> workflow CANCELLED and export blocked")
    void scenarioC_rejectedInvoiceBlocksExportAndCancelsWorkflow() throws Exception {
        String ownerToken = loginAndGetToken("admin@opspilot.io", "Password123!");
        String approverToken = loginAndGetToken("approver@opspilot.io", "Password123!");
        String code = shortCode();

        MvcResult supRes = mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "REJ-" + code,
                                "name", "Reject Supplier " + code,
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String supName = "Reject Supplier " + code;
        String supplierId = objectMapper.readTree(supRes.getResponse().getContentAsString()).path("data").path("id").asText();
        String poId = createMatchingPurchaseOrder(ownerToken, supplierId, "REJ-" + code, new BigDecimal("250.00"));

        byte[] pdfBytes = buildMinimalPdf(
                "Invoice Number: INV-REJ-" + code,
                "Supplier: " + supName,
                "Date: " + LocalDate.now(),
                "Total: 250.00"
        );
        MockMultipartFile file = new MockMultipartFile("file", "reject-" + code + ".pdf", "application/pdf", pdfBytes);
        MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/invoices/upload")
                        .file(file)
                        .param("purchaseOrderId", poId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String invoiceId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data").path("id").asText();
        String executionId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data").path("workflowExecutionId").asText();

        MvcResult inboxRes = mockMvc.perform(get("/api/v1/approvals/inbox?size=50")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andReturn();
        String taskId = null;
        for (JsonNode t : objectMapper.readTree(inboxRes.getResponse().getContentAsString()).path("data").path("content")) {
            if (invoiceId.equals(t.path("invoiceId").asText())) {
                taskId = t.path("id").asText();
                break;
            }
        }
        assertThat(taskId).isNotNull();

        mockMvc.perform(post("/api/v1/approvals/" + taskId + "/decide")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "REJECTED", "comments", "Unauthorized purchase"))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/executions/" + executionId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/exports/invoices/" + invoiceId)
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"format\":\"CSV\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Scenario D: Workflow failure retry preserves attempt history without duplicate side effects")
    void scenarioD_workflowRetryPreservesAttemptHistory() throws Exception {
        String ownerToken = loginAndGetToken("admin@opspilot.io", "Password123!");
        String approverToken = loginAndGetToken("approver@opspilot.io", "Password123!");
        String code = shortCode();

        MvcResult supRes = mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "RTY-" + code,
                                "name", "Retry Supplier " + code,
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isOk())
                .andReturn();

        byte[] pdfBytes = buildMinimalPdf(
                "Invoice Number: INV-RTY-" + code,
                "Supplier: Retry Supplier " + code,
                "Date: " + LocalDate.now(),
                "Total: 1180.00"
        );
        MockMultipartFile file = new MockMultipartFile("file", "retry-" + code + ".pdf", "application/pdf", pdfBytes);

        String supplierId = objectMapper.readTree(supRes.getResponse().getContentAsString()).path("data").path("id").asText();
        String poId = createMatchingPurchaseOrder(ownerToken, supplierId, "RTY-" + code, new BigDecimal("1180.00"));

        MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/invoices/upload")
                        .file(file)
                        .param("purchaseOrderId", poId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        String invoiceId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data").path("id").asText();
        String executionIdStr = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("data").path("workflowExecutionId").asText();
        UUID executionId = UUID.fromString(executionIdStr);

        // Approve task cleanly first
        MvcResult inboxRes = mockMvc.perform(get("/api/v1/approvals/inbox?size=50")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andReturn();
        String taskId = null;
        for (JsonNode t : objectMapper.readTree(inboxRes.getResponse().getContentAsString()).path("data").path("content")) {
            if (invoiceId.equals(t.path("invoiceId").asText())) {
                taskId = t.path("id").asText();
                break;
            }
        }
        assertThat(taskId).isNotNull();

        // Simulate prior FAILED attempt at export-1 node in persisted execution history
        WorkflowExecution execution = executionRepository.findById(executionId).orElseThrow();
        execution.setStatus(WorkflowExecution.Status.FAILED);
        execution.setErrorMessage("Simulated transient ERP failure");
        executionRepository.save(execution);

        WorkflowNodeExecution failedExport = new WorkflowNodeExecution(executionId, "export-1", "EXPORT_INVOICE", executionId + "-export-1-1");
        failedExport.setAttemptNumber(1);
        failedExport.setStatus(WorkflowNodeExecution.Status.FAILED);
        failedExport.setErrorDetails("Simulated transient failure");
        nodeExecutionRepository.save(failedExport);

        // Mark invoice approved so retry at export-1 can succeed
        mockMvc.perform(post("/api/v1/approvals/" + taskId + "/decide")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "APPROVED", "comments", "Approved before retry"))))
                .andExpect(status().isOk());

        // Retry execution at failed node -> attempt 2 created while attempt 1 stays FAILED!
        mockMvc.perform(post("/api/v1/executions/" + executionIdStr + "/retry")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        List<WorkflowNodeExecution> exportAttempts = nodeExecutionRepository
                .findByWorkflowExecutionIdAndNodeIdOrderByAttemptNumberAsc(executionId, "export-1");
        assertThat(exportAttempts).hasSize(2);
        assertThat(exportAttempts.get(0).getAttemptNumber()).isEqualTo(1);
        assertThat(exportAttempts.get(0).getStatus()).isEqualTo(WorkflowNodeExecution.Status.FAILED);
        assertThat(exportAttempts.get(1).getAttemptNumber()).isEqualTo(2);
        assertThat(exportAttempts.get(1).getStatus()).isEqualTo(WorkflowNodeExecution.Status.COMPLETED);
    }

    @Test
    @DisplayName("Scenario E: Full commerce lifecycle (seller product -> customer cart -> checkout -> payment -> ship -> deliver -> return RESTOCK -> refund)")
    void scenarioE_fullCommerceLifecycleEndToEnd() throws Exception {
        String code = shortCode();
        String sellerEmail = "seller." + code.toLowerCase() + "@testcommerce.io";
        String customerEmail = "buyer." + code.toLowerCase() + "@testcommerce.io";
        String sku = "SKU-E2E-" + code;

        JsonNode sellerAuth = registerAndGetAuth(Map.of(
                "email", sellerEmail,
                "password", "Password123!",
                "fullName", "Vendor " + code,
                "role", "SELLER"
        ));
        String sellerToken = sellerAuth.path("accessToken").asText();

        JsonNode customerAuth = registerAndGetAuth(Map.of(
                "email", customerEmail,
                "password", "Password123!",
                "fullName", "Buyer " + code,
                "role", "CUSTOMER"
        ));
        String customerToken = customerAuth.path("accessToken").asText();

        // 1. Seller creates active product with stock = 10
        mockMvc.perform(post("/api/v1/seller/products")
                        .header("Authorization", "Bearer " + sellerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Industrial Switch " + code,
                                "description", "High reliability network switch",
                                "price", 200.00,
                                "currency", "EUR",
                                "initialSku", sku,
                                "initialStock", 10
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currency").value("EUR"));

        // 2. Customer adds 2 units to cart (EUR currency derived automatically!) & checks out
        mockMvc.perform(post("/api/v1/cart/items")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("sku", sku, "quantity", 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.totalAmount").value(400.00));

        MvcResult checkoutRes = mockMvc.perform(post("/api/v1/orders/checkout")
                        .header("Authorization", "Bearer " + customerToken)
                        .header("Idempotency-Key", "idem-" + code)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("shippingAddress", "100 Harbor Rd"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andReturn();
        String orderId = objectMapper.readTree(checkoutRes.getResponse().getContentAsString()).path("id").asText();

        // 3. Payment succeeds
        mockMvc.perform(post("/api/v1/payments/initiate")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("orderId", orderId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        // Paid order cannot be cancelled directly
        mockMvc.perform(post("/api/v1/orders/" + orderId + "/cancel")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "Changed mind"))))
                .andExpect(status().isUnprocessableEntity());

        // 4. Seller dispatches and confirms delivery
        MvcResult shipRes = mockMvc.perform(post("/api/v1/fulfilment/shipments")
                        .header("Authorization", "Bearer " + sellerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "orderId", orderId,
                                "carrier", "FedEx",
                                "trackingNumber", "FDX-" + code
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SHIPPED"))
                .andReturn();
        String shipmentId = objectMapper.readTree(shipRes.getResponse().getContentAsString()).path("id").asText();

        mockMvc.perform(post("/api/v1/fulfilment/shipments/" + shipmentId + "/delivered")
                        .header("Authorization", "Bearer " + sellerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));

        // 5. Customer requests return -> Seller approves & receives RESTOCK -> Refund issued
        MvcResult retRes = mockMvc.perform(post("/api/v1/returns")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("orderId", orderId, "reason", "Wrong voltage"))))
                .andExpect(status().isCreated())
                .andReturn();
        String returnId = objectMapper.readTree(retRes.getResponse().getContentAsString()).path("id").asText();

        // Duplicate active return blocked
        mockMvc.perform(post("/api/v1/returns")
                        .header("Authorization", "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("orderId", orderId, "reason", "Duplicate"))))
                .andExpect(status().isUnprocessableEntity());

        mockMvc.perform(post("/api/v1/returns/" + returnId + "/decision")
                        .header("Authorization", "Bearer " + sellerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("approved", true, "comments", "Accepted"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/returns/" + returnId + "/receive")
                        .header("Authorization", "Bearer " + sellerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("restockDecision", "RESTOCK"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/returns/refunds")
                        .header("Authorization", "Bearer " + sellerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "orderId", orderId,
                                "returnRequestId", returnId,
                                "amount", 400.00,
                                "reason", "Restocked full return"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(400.00));

        // Stock returned from 8 back to 10
        mockMvc.perform(get("/api/v1/inventory/" + sku)
                        .header("Authorization", "Bearer " + sellerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onHand").value(10));
    }

    @Test
    @DisplayName("Scenario F: PO receiving increases warehouse stock, prevents duplicates, and fails loudly on unknown SKUs")
    void scenarioF_purchaseOrderReceivingAndStrictSkuValidation() throws Exception {
        String ownerToken = loginAndGetToken("admin@opspilot.io", "Password123!");
        String code = shortCode();

        MvcResult beforeInvRes = mockMvc.perform(get("/api/v1/inventory/SKU-AUDIO-PRO-BLK")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andReturn();
        int initialOnHand = objectMapper.readTree(beforeInvRes.getResponse().getContentAsString()).path("onHand").asInt();

        // 1. Valid tracked SKU PO -> receive succeeds and increases onHand by 5
        MvcResult poRes = mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purchaseOrderNumber", "PO-WH-" + code,
                                "issueDate", LocalDate.now().toString(),
                                "currency", "USD",
                                "lines", List.of(Map.of(
                                        "sku", "SKU-AUDIO-PRO-BLK",
                                        "description", "Audio Pro Headphones",
                                        "quantity", 5,
                                        "unitPrice", 120.00,
                                        "taxRate", 0
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String poId = objectMapper.readTree(poRes.getResponse().getContentAsString()).path("data").path("id").asText();

        mockMvc.perform(post("/api/v1/purchase-orders/" + poId + "/receive")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECEIVED"));

        mockMvc.perform(get("/api/v1/inventory/SKU-AUDIO-PRO-BLK")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onHand").value(initialOnHand + 5));

        // Duplicate receipt blocked
        mockMvc.perform(post("/api/v1/purchase-orders/" + poId + "/receive")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isUnprocessableEntity());

        // 2. Unknown SKU PO -> receive fails BEFORE changing PO status to RECEIVED
        MvcResult badPoRes = mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purchaseOrderNumber", "PO-BADSKU-" + code,
                                "issueDate", LocalDate.now().toString(),
                                "currency", "USD",
                                "lines", List.of(Map.of(
                                        "sku", "SKU-DOES-NOT-EXIST-" + code,
                                        "description", "Phantom Item",
                                        "quantity", 3,
                                        "unitPrice", 50.00,
                                        "taxRate", 0
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String badPoId = objectMapper.readTree(badPoRes.getResponse().getContentAsString()).path("data").path("id").asText();

        mockMvc.perform(post("/api/v1/purchase-orders/" + badPoId + "/receive")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isUnprocessableEntity());

        mockMvc.perform(get("/api/v1/purchase-orders/" + badPoId)
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));
    }

    @Test
    @DisplayName("Scenario G: Strict multi-tenant isolation, platform ADMIN separation, and CUSTOMER isolation")
    void scenarioG_multiTenantIsolationAndPlatformAdminBoundary() throws Exception {
        String code = shortCode();
        String orgAOwnerToken = loginAndGetToken("admin@opspilot.io", "Password123!");

        // Create supplier in Org A
        MvcResult orgASup = mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + orgAOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "ORGA-" + code,
                                "name", "Org A Exclusive " + code,
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String orgASupplierId = objectMapper.readTree(orgASup.getResponse().getContentAsString()).path("data").path("id").asText();

        // Register separate Org B OWNER
        JsonNode orgBAuth = registerAndGetAuth(Map.of(
                "email", "owner." + code.toLowerCase() + "@orgb.io",
                "password", "Password123!",
                "firstName", "OrgB",
                "lastName", "Owner",
                "organizationName", "Org B Corp " + code
        ));
        String orgBOwnerToken = orgBAuth.path("accessToken").asText();

        // Org B cannot read Org A's supplier or invoices
        mockMvc.perform(get("/api/v1/suppliers/" + orgASupplierId)
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isNotFound());

        // Org B OWNER cannot inspect/receive Org A's warehouse SKUs or view Org A commerce orders
        mockMvc.perform(get("/api/v1/inventory/SKU-AUDIO-PRO-BLK")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/inventory")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());

        mockMvc.perform(get("/api/v1/orders/manage")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());

        MvcResult orgBPoRes = mockMvc.perform(post("/api/v1/purchase-orders")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "purchaseOrderNumber", "PO-ORGB-" + code,
                                "issueDate", LocalDate.now().toString(),
                                "currency", "USD",
                                "lines", List.of(Map.of(
                                        "sku", "SKU-AUDIO-PRO-BLK",
                                        "description", "Cross-tenant probe",
                                        "quantity", 1,
                                        "unitPrice", 10.00,
                                        "taxRate", 0
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String orgBPoId = objectMapper.readTree(orgBPoRes.getResponse().getContentAsString()).path("data").path("id").asText();

        mockMvc.perform(post("/api/v1/purchase-orders/" + orgBPoId + "/receive")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isUnprocessableEntity());

        // Publishing two workflows in Org B automatically keeps only the latest published workflow ACTIVE
        String wfGraph = """
                {"nodes":[
                  {"id":"start-1","type":"START","label":"Start"},
                  {"id":"end-1","type":"END","label":"End"}
                ],"edges":[
                  {"id":"e1","source":"start-1","target":"end-1"}
                ]}""";
        MvcResult wf1Res = mockMvc.perform(post("/api/v1/workflows")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "WF One " + code, "description", "First"))))
                .andExpect(status().isOk())
                .andReturn();
        String wf1Id = objectMapper.readTree(wf1Res.getResponse().getContentAsString()).path("data").path("id").asText();
        mockMvc.perform(post("/api/v1/workflows/" + wf1Id + "/publish")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wfGraph))
                .andExpect(status().isOk());

        MvcResult wf2Res = mockMvc.perform(post("/api/v1/workflows")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "WF Two " + code, "description", "Second"))))
                .andExpect(status().isOk())
                .andReturn();
        String wf2Id = objectMapper.readTree(wf2Res.getResponse().getContentAsString()).path("data").path("id").asText();
        mockMvc.perform(post("/api/v1/workflows/" + wf2Id + "/publish")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wfGraph))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/workflows/" + wf1Id)
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.status").value("INACTIVE"));

        mockMvc.perform(get("/api/v1/workflows/" + wf2Id)
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definition.status").value("ACTIVE"));

        // Org B OWNER is blocked from Platform Super-Admin endpoints (/admin/users, /admin/reports, /admin/categories)
        mockMvc.perform(get("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/reports/metrics")
                        .header("Authorization", "Bearer " + orgBOwnerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/admin/categories")
                        .header("Authorization", "Bearer " + orgBOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Forbidden Cat", "slug", "forbidden-" + code.toLowerCase()))))
                .andExpect(status().isForbidden());

        // Self-registered CUSTOMER does NOT join Org A and is blocked from AP endpoints
        JsonNode customerAuth = registerAndGetAuth(Map.of(
                "email", "cust." + code.toLowerCase() + "@shopper.io",
                "password", "Password123!",
                "fullName", "Shopper " + code,
                "role", "CUSTOMER"
        ));
        String customerToken = customerAuth.path("accessToken").asText();
        assertThat(customerAuth.path("organization").isNull() || customerAuth.path("organization").isMissingNode()).isTrue();

        mockMvc.perform(get("/api/v1/invoices")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/organizations/current")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Scenario H: RBAC enforcement across VIEWER, OPERATOR, SELLER, and ProdSecurityValidator")
    void scenarioH_rbacAndProdValidatorEnforcement() throws Exception {
        String viewerToken = loginAndGetToken("viewer@opspilot.io", "Password123!");
        String operatorToken = loginAndGetToken("operator@opspilot.io", "Password123!");
        String code = shortCode();

        // VIEWER cannot create supplier or upload invoice or trigger validation
        mockMvc.perform(post("/api/v1/suppliers")
                        .header("Authorization", "Bearer " + viewerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "supplierCode", "VWR-" + code,
                                "name", "Blocked Supplier",
                                "defaultCurrency", "USD"
                        ))))
                .andExpect(status().isForbidden());

        MockMultipartFile file = new MockMultipartFile("file", "viewer.pdf", "application/pdf", buildMinimalPdf("Invoice Number: VWR-1 Total: 100.00"));
        mockMvc.perform(multipart("/api/v1/invoices/upload")
                        .file(file)
                        .header("Authorization", "Bearer " + viewerToken))
                .andExpect(status().isForbidden());

        // OPERATOR cannot decide approvals
        mockMvc.perform(post("/api/v1/approvals/" + UUID.randomUUID() + "/decide")
                        .header("Authorization", "Bearer " + operatorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "APPROVED", "comments", "Self approve attempt"))))
                .andExpect(status().isForbidden());

        // ProdSecurityValidator fails startup if dev default secrets remain in production profile
        ProdSecurityValidator badJwtValidator = new ProdSecurityValidator(
                "StrongProductionDbPassword2026!",
                "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970",
                "whsec_real_prod_secret_key_999",
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        );
        assertThatThrownBy(badJwtValidator::validateProductionConfiguration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");

        ProdSecurityValidator badWebhookValidator = new ProdSecurityValidator(
                "StrongProductionDbPassword2026!",
                "CustomStrongProductionJwtSecretKeyWithMinimum32Chars!",
                "whsec_test_mock_secret_key_12345",
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        );
        assertThatThrownBy(badWebhookValidator::validateProductionConfiguration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PAYMENT_WEBHOOK_SECRET");
    }
}
