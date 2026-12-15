package com.operationspilot.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.approval.entity.ApprovalTask;
import com.operationspilot.approval.repository.ApprovalTaskRepository;
import com.operationspilot.admin.entity.OrganizationSettings;
import com.operationspilot.admin.repository.OrganizationSettingsRepository;
import com.operationspilot.audit.service.AuditService;
import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.validation.dto.PoMatchResult;
import com.operationspilot.validation.service.PurchaseOrderMatchingService;
import com.operationspilot.workflow.entity.*;
import com.operationspilot.workflow.model.*;
import com.operationspilot.workflow.node.NodeExecutionContext;
import com.operationspilot.workflow.node.NodeExecutionResult;
import com.operationspilot.workflow.node.NodeExecutorRegistry;
import com.operationspilot.workflow.node.WorkflowNodeExecutor;
import com.operationspilot.workflow.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
public class WorkflowEngineService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowEngineService.class);

    private final WorkflowDefinitionRepository definitionRepository;
    private final WorkflowVersionRepository versionRepository;
    private final WorkflowExecutionRepository executionRepository;
    private final WorkflowNodeExecutionRepository nodeExecutionRepository;
    private final InvoiceRepository invoiceRepository;
    private final NodeExecutorRegistry executorRegistry;
    private final WorkflowValidationService validationService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private ApprovalTaskRepository approvalTaskRepository;
    private PurchaseOrderMatchingService poMatchingService;
    private OrganizationSettingsRepository settingsRepository;

    @Autowired
    public WorkflowEngineService(
            WorkflowDefinitionRepository definitionRepository,
            WorkflowVersionRepository versionRepository,
            WorkflowExecutionRepository executionRepository,
            WorkflowNodeExecutionRepository nodeExecutionRepository,
            InvoiceRepository invoiceRepository,
            NodeExecutorRegistry executorRegistry,
            WorkflowValidationService validationService,
            AuditService auditService,
            ObjectMapper objectMapper) {
        this.definitionRepository = definitionRepository;
        this.versionRepository = versionRepository;
        this.executionRepository = executionRepository;
        this.nodeExecutionRepository = nodeExecutionRepository;
        this.invoiceRepository = invoiceRepository;
        this.executorRegistry = executorRegistry;
        this.validationService = validationService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    public void setApprovalTaskRepository(ApprovalTaskRepository approvalTaskRepository) {
        this.approvalTaskRepository = approvalTaskRepository;
    }

    @Autowired(required = false)
    public void setPoMatchingService(PurchaseOrderMatchingService poMatchingService) {
        this.poMatchingService = poMatchingService;
    }

    @Autowired(required = false)
    public void setSettingsRepository(OrganizationSettingsRepository settingsRepository) {
        this.settingsRepository = settingsRepository;
    }

    @Transactional
    public WorkflowExecution triggerInvoiceWorkflow(UUID invoiceId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Invoice invoice = invoiceRepository.findByIdAndOrganizationId(invoiceId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoiceId));

        cancelOpenWorkForInvoice(invoice.getId(), "Restarted/reprocessed invoice workflow");

        WorkflowDefinition def = definitionRepository.findFirstByOrganizationIdAndStatusOrderByUpdatedAtDesc(orgId, "ACTIVE")
                .or(() -> definitionRepository.findByOrganizationIdAndStatus(orgId, "ACTIVE"))
                .orElseGet(() -> seedDefaultWorkflowForOrganization(orgId, null));

        WorkflowVersion version = versionRepository.findByWorkflowDefinitionIdOrderByVersionNumberDesc(def.getId())
                .stream().findFirst()
                .orElseThrow(() -> new ApiException("No published workflow version found", HttpStatus.BAD_REQUEST, "NO_WORKFLOW_VERSION"));

        WorkflowExecution execution = new WorkflowExecution(
                orgId,
                def.getId(),
                version.getId(),
                "INVOICE",
                invoice.getId()
        );
        execution.setStatus(WorkflowExecution.Status.RUNNING);
        execution.setStartedAt(Instant.now());
        execution = executionRepository.save(execution);

        invoice.setWorkflowExecutionId(execution.getId());
        invoiceRepository.save(invoice);

        // Schedule START node
        try {
            WorkflowGraph graph = objectMapper.readValue(version.getGraphDefinitionJson(), WorkflowGraph.class);
            WorkflowNode startNode = graph.getNodes().stream()
                    .filter(n -> n.getType() == NodeType.START)
                    .findFirst()
                    .orElseThrow(() -> new ApiException("Workflow has no START node", HttpStatus.INTERNAL_SERVER_ERROR, "CORRUPT_WORKFLOW_GRAPH"));

            executeNodeStep(execution, graph, startNode, buildHydratedContext(execution));

        } catch (Exception e) {
            log.error("Failed to parse workflow graph: {}", e.getMessage(), e);
            execution.setStatus(WorkflowExecution.Status.FAILED);
            execution.setErrorMessage("Graph execution failed: " + e.getMessage());
            execution.setCompletedAt(Instant.now());
            executionRepository.save(execution);
        }

        return execution;
    }

    @Transactional
    public void executeNodeStep(WorkflowExecution execution, WorkflowGraph graph, WorkflowNode node, Map<String, Object> contextData) {
        executeNodeStepInternal(execution, graph, node, contextData, new HashSet<>(), new HashSet<>());
    }

    private void executeNodeStepInternal(
            WorkflowExecution execution,
            WorkflowGraph graph,
            WorkflowNode node,
            Map<String, Object> contextData,
            Set<String> activePath,
            Set<String> completedInRun) {
        if (!activePath.add(node.getId())) {
            execution.setStatus(WorkflowExecution.Status.FAILED);
            execution.setErrorCode("WORKFLOW_CYCLE_DETECTED");
            execution.setErrorMessage("Cycle detected during execution at node " + node.getId());
            execution.setCompletedAt(Instant.now());
            executionRepository.save(execution);
            return;
        }
        try {
            if (completedInRun.contains(node.getId())) {
                return;
            }

            List<WorkflowNodeExecution> rawAttempts =
                    nodeExecutionRepository.findByWorkflowExecutionIdAndNodeIdOrderByAttemptNumberAsc(execution.getId(), node.getId());
            List<WorkflowNodeExecution> priorAttempts = rawAttempts != null ? rawAttempts : Collections.emptyList();
            WorkflowNodeExecution latestAttempt = priorAttempts.isEmpty() ? null : priorAttempts.get(priorAttempts.size() - 1);
            if (latestAttempt != null && latestAttempt.getStatus() == WorkflowNodeExecution.Status.COMPLETED) {
                completedInRun.add(node.getId());
                advanceOutgoingNodes(execution, graph, node, contextData, null, activePath, completedInRun);
                return;
            }

            int attemptNumber = priorAttempts.stream()
                    .mapToInt(WorkflowNodeExecution::getAttemptNumber)
                    .max()
                    .orElse(0) + 1;
            String idempotencyKey = String.format("%s-%s-%d", execution.getId(), node.getId(), attemptNumber);
            WorkflowNodeExecution nodeExec = new WorkflowNodeExecution(execution.getId(), node.getId(), node.getType().name(), idempotencyKey);
            nodeExec.setAttemptNumber(attemptNumber);
            nodeExec.setStatus(WorkflowNodeExecution.Status.RUNNING);
            nodeExec.setStartedAt(Instant.now());
            nodeExec = nodeExecutionRepository.save(nodeExec);

            WorkflowNodeExecutor executor = executorRegistry.getExecutor(node.getType());
            NodeExecutionContext ctx = new NodeExecutionContext(
                    execution.getId(),
                    execution.getOrganizationId(),
                    execution.getBusinessReferenceId(),
                    node.getId(),
                    node.getType().name(),
                    contextData
            );

            long startMs = System.currentTimeMillis();
            NodeExecutionResult result;
            try {
                result = executor.execute(ctx, node.getConfig());
            } catch (Exception ex) {
                result = NodeExecutionResult.failed("Unhandled executor exception: " + ex.getMessage());
            }
            long duration = System.currentTimeMillis() - startMs;

            nodeExec.setDurationMs(duration);
            nodeExec.setCompletedAt(Instant.now());
            nodeExec.setStatus(result.getStatus());
            nodeExec.setOutputSnapshot(result.getOutputSnapshot());
            nodeExec.setErrorDetails(result.getErrorDetails());
            nodeExecutionRepository.save(nodeExec);

            if (result.getStatus() == WorkflowNodeExecution.Status.WAITING_APPROVAL) {
                execution.setStatus(WorkflowExecution.Status.WAITING_APPROVAL);
                executionRepository.save(execution);
                log.info("Workflow execution {} paused waiting for approval/review at node {}", execution.getId(), node.getId());
                return;
            }

            if (result.getStatus() == WorkflowNodeExecution.Status.FAILED) {
                execution.setStatus(WorkflowExecution.Status.FAILED);
                execution.setErrorCode("NODE_FAILED");
                execution.setErrorMessage("Node " + node.getId() + " failed: " + result.getErrorDetails());
                execution.setCompletedAt(Instant.now());
                executionRepository.save(execution);
                return;
            }

            completedInRun.add(node.getId());

            // Terminal node check
            if (node.getType() == NodeType.END) {
                execution.setStatus(WorkflowExecution.Status.COMPLETED);
                execution.setCompletedAt(Instant.now());
                executionRepository.save(execution);
                auditService.recordSystemEvent(execution.getOrganizationId(), "WORKFLOW_COMPLETED", "WORKFLOW_EXECUTION",
                        execution.getId().toString(), "RUNNING", "COMPLETED");
                return;
            }

            advanceOutgoingNodes(execution, graph, node, contextData, result.getSelectedBranch(), activePath, completedInRun);
        } finally {
            activePath.remove(node.getId());
        }
    }

    private void advanceOutgoingNodes(
            WorkflowExecution execution,
            WorkflowGraph graph,
            WorkflowNode node,
            Map<String, Object> contextData,
            String selectedBranch,
            Set<String> activePath,
            Set<String> completedInRun) {
        List<WorkflowEdge> outgoing = graph.getOutgoingEdges(node.getId());
        for (WorkflowEdge edge : outgoing) {
            if (selectedBranch != null && edge.getConditionBranch() != null
                    && !edge.getConditionBranch().equalsIgnoreCase(selectedBranch)) {
                continue;
            }
            WorkflowNode nextNode = graph.findNode(edge.getTarget());
            if (nextNode != null) {
                executeNodeStepInternal(execution, graph, nextNode, contextData, activePath, completedInRun);
                if (execution.getStatus() == WorkflowExecution.Status.FAILED
                        || execution.getStatus() == WorkflowExecution.Status.WAITING_APPROVAL) {
                    return;
                }
            }
        }
    }

    @Transactional
    public void resumeWorkflowAfterApproval(UUID workflowExecutionId) {
        WorkflowExecution execution = executionRepository.findById(workflowExecutionId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowExecution", workflowExecutionId));

        if (execution.getStatus() != WorkflowExecution.Status.WAITING_APPROVAL) {
            return;
        }

        final UUID versionId = execution.getWorkflowVersionId();
        WorkflowVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowVersion", versionId));

        UUID previousTenant = TenantContext.getCurrentTenant();
        try {
            TenantContext.setCurrentTenant(execution.getOrganizationId());
            WorkflowGraph graph = objectMapper.readValue(version.getGraphDefinitionJson(), WorkflowGraph.class);
            execution.setStatus(WorkflowExecution.Status.RUNNING);
            executionRepository.save(execution);

            Map<String, Object> contextData = buildHydratedContext(execution);
            List<WorkflowNodeExecution> waitingNodes = nodeExecutionRepository.findByWorkflowExecutionIdOrderByCreatedAtAsc(workflowExecutionId)
                    .stream()
                    .filter(ne -> ne.getStatus() == WorkflowNodeExecution.Status.WAITING_APPROVAL)
                    .toList();

            Set<String> activePath = new HashSet<>();
            Set<String> completedInRun = new HashSet<>();
            for (WorkflowNodeExecution waitingNode : waitingNodes) {
                waitingNode.setStatus(WorkflowNodeExecution.Status.COMPLETED);
                waitingNode.setCompletedAt(Instant.now());
                nodeExecutionRepository.save(waitingNode);
                completedInRun.add(waitingNode.getNodeId());

                WorkflowNode node = graph.findNode(waitingNode.getNodeId());
                if (node != null) {
                    advanceOutgoingNodes(execution, graph, node, contextData, null, activePath, completedInRun);
                }
            }
        } catch (Exception e) {
            log.error("Failed to resume workflow {}: {}", workflowExecutionId, e.getMessage(), e);
            execution.setStatus(WorkflowExecution.Status.FAILED);
            execution.setErrorCode("RESUME_FAILED");
            execution.setErrorMessage("Workflow resume failed: " + e.getMessage());
            execution.setCompletedAt(Instant.now());
            executionRepository.save(execution);
        } finally {
            if (previousTenant != null) {
                TenantContext.setCurrentTenant(previousTenant);
            } else {
                TenantContext.clear();
            }
        }
    }

    @Transactional
    public WorkflowExecution resumeManualReview(UUID invoiceId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Invoice invoice = invoiceRepository.findByIdAndOrganizationId(invoiceId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoiceId));

        WorkflowExecution execution = null;
        if (invoice.getWorkflowExecutionId() != null) {
            execution = executionRepository.findByIdAndOrganizationId(invoice.getWorkflowExecutionId(), orgId).orElse(null);
        }
        if (execution == null) {
            execution = executionRepository.findByBusinessReferenceIdOrderByCreatedAtDesc(invoiceId).stream()
                    .filter(e -> orgId.equals(e.getOrganizationId()) && e.getStatus() == WorkflowExecution.Status.WAITING_APPROVAL)
                    .findFirst()
                    .orElse(null);
        }

        if (execution == null || execution.getStatus() != WorkflowExecution.Status.WAITING_APPROVAL) {
            return execution;
        }

        final UUID versionId = execution.getWorkflowVersionId();
        WorkflowVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowVersion", versionId));

        try {
            WorkflowGraph graph = objectMapper.readValue(version.getGraphDefinitionJson(), WorkflowGraph.class);
            List<WorkflowNodeExecution> reviewNodes = nodeExecutionRepository.findByWorkflowExecutionIdOrderByCreatedAtAsc(execution.getId())
                    .stream()
                    .filter(ne -> ne.getStatus() == WorkflowNodeExecution.Status.WAITING_APPROVAL
                            && NodeType.MANUAL_REVIEW.name().equals(ne.getNodeType()))
                    .toList();

            if (reviewNodes.isEmpty()) {
                return execution;
            }

            execution.setStatus(WorkflowExecution.Status.RUNNING);
            executionRepository.save(execution);

            Map<String, Object> contextData = buildHydratedContext(execution);
            Set<String> activePath = new HashSet<>();
            Set<String> completedInRun = new HashSet<>();
            for (WorkflowNodeExecution reviewNode : reviewNodes) {
                reviewNode.setStatus(WorkflowNodeExecution.Status.COMPLETED);
                reviewNode.setCompletedAt(Instant.now());
                nodeExecutionRepository.save(reviewNode);
                completedInRun.add(reviewNode.getNodeId());

                WorkflowNode node = graph.findNode(reviewNode.getNodeId());
                if (node != null) {
                    advanceOutgoingNodes(execution, graph, node, contextData, null, activePath, completedInRun);
                }
            }
            return execution;
        } catch (Exception e) {
            execution.setStatus(WorkflowExecution.Status.FAILED);
            execution.setErrorCode("MANUAL_REVIEW_RESUME_FAILED");
            execution.setErrorMessage("Manual review resume failed: " + e.getMessage());
            execution.setCompletedAt(Instant.now());
            return executionRepository.save(execution);
        }
    }

    public Map<String, Object> buildHydratedContext(WorkflowExecution execution) {
        Map<String, Object> context = new HashMap<>();
        if (execution == null || execution.getBusinessReferenceId() == null) {
            return context;
        }
        invoiceRepository.findById(execution.getBusinessReferenceId()).ifPresent(invoice -> {
            context.put("totalAmount", invoice.getTotalAmount());
            context.put("subtotal", invoice.getSubtotal());
            context.put("taxAmount", invoice.getTaxAmount());
            context.put("currency", invoice.getCurrency());
            context.put("approvalThresholdAmount", new java.math.BigDecimal("5000.00"));
            context.put("autoExportApproved", false);
            if (settingsRepository != null) {
                settingsRepository.findByOrganizationId(invoice.getOrganizationId()).ifPresent(settings -> {
                    context.put("approvalThresholdAmount", settings.getApprovalThresholdAmount());
                    context.put("autoExportApproved", settings.isAutoExportApproved());
                });
            }
            if (invoice.getValidationStatus() != null) {
                context.put("validationStatus", invoice.getValidationStatus().name());
            }
            if (invoice.getExtractedData() != null && !invoice.getExtractedData().isBlank()) {
                try {
                    JsonNode root = objectMapper.readTree(invoice.getExtractedData());
                    if (root.hasNonNull("averageConfidence")) {
                        context.put("averageConfidence", root.get("averageConfidence").asDouble());
                    }
                } catch (Exception ignored) {
                }
            }
            if (poMatchingService != null) {
                try {
                    PoMatchResult poMatchResult = poMatchingService.matchInvoice(invoice);
                    context.put("poMatchResult", poMatchResult);
                    context.put("poMatchOutcome", poMatchResult.getOutcome().name());
                } catch (Exception ignored) {
                }
            }
        });
        return context;
    }

    private void cancelOpenWorkForInvoice(UUID invoiceId, String reason) {
        if (approvalTaskRepository != null) {
            List<ApprovalTask> tasks = approvalTaskRepository.findByInvoiceId(invoiceId);
            if (tasks != null) {
                for (ApprovalTask task : tasks) {
                    if (task.getStatus() == ApprovalTask.Status.PENDING) {
                        task.setStatus(ApprovalTask.Status.CANCELLED);
                        task.setUpdatedAt(Instant.now());
                        approvalTaskRepository.save(task);
                    }
                }
            }
        }
        List<WorkflowExecution> activeExecutions = executionRepository.findByBusinessReferenceIdOrderByCreatedAtDesc(invoiceId);
        if (activeExecutions != null) {
            for (WorkflowExecution exec : activeExecutions) {
                if (exec.getStatus() == WorkflowExecution.Status.RUNNING
                        || exec.getStatus() == WorkflowExecution.Status.WAITING_APPROVAL) {
                    cancelWorkflowExecution(exec.getId(), reason);
                }
            }
        }
    }

    @Transactional
    public void cancelWorkflowExecution(UUID workflowExecutionId, String reason) {
        WorkflowExecution execution = executionRepository.findById(workflowExecutionId).orElse(null);
        if (execution != null && (execution.getStatus() == WorkflowExecution.Status.RUNNING || execution.getStatus() == WorkflowExecution.Status.WAITING_APPROVAL)) {
            execution.setStatus(WorkflowExecution.Status.CANCELLED);
            execution.setErrorMessage("Execution cancelled: " + reason);
            execution.setCompletedAt(Instant.now());
            executionRepository.save(execution);
            auditService.recordSystemEvent(execution.getOrganizationId(), "WORKFLOW_CANCELLED", "WORKFLOW_EXECUTION",
                    execution.getId().toString(), "WAITING_APPROVAL", "CANCELLED");
        }
    }

    @Transactional
    public WorkflowExecution startWorkflow(UUID workflowDefinitionId, UUID invoiceId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Invoice invoice = invoiceRepository.findByIdAndOrganizationId(invoiceId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoiceId));

        cancelOpenWorkForInvoice(invoice.getId(), "Started new workflow execution");

        WorkflowDefinition def = definitionRepository.findByIdAndOrganizationId(workflowDefinitionId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowDefinition", workflowDefinitionId));

        WorkflowVersion version = versionRepository.findByWorkflowDefinitionIdOrderByVersionNumberDesc(def.getId())
                .stream().findFirst()
                .orElseThrow(() -> new ApiException("No published workflow version found for workflow: " + def.getName(), HttpStatus.BAD_REQUEST, "NO_WORKFLOW_VERSION"));

        WorkflowExecution execution = new WorkflowExecution(
                orgId,
                def.getId(),
                version.getId(),
                "INVOICE",
                invoice.getId()
        );
        execution.setStatus(WorkflowExecution.Status.RUNNING);
        execution.setStartedAt(Instant.now());
        execution = executionRepository.save(execution);

        invoice.setWorkflowExecutionId(execution.getId());
        invoiceRepository.save(invoice);

        try {
            WorkflowGraph graph = objectMapper.readValue(version.getGraphDefinitionJson(), WorkflowGraph.class);
            WorkflowNode startNode = graph.getNodes().stream()
                    .filter(n -> n.getType() == NodeType.START)
                    .findFirst()
                    .orElseThrow(() -> new ApiException("Workflow has no START node", HttpStatus.INTERNAL_SERVER_ERROR, "CORRUPT_WORKFLOW_GRAPH"));

            executeNodeStep(execution, graph, startNode, buildHydratedContext(execution));
        } catch (Exception e) {
            log.error("Failed to execute workflow: {}", e.getMessage(), e);
            execution.setStatus(WorkflowExecution.Status.FAILED);
            execution.setErrorMessage("Graph execution failed: " + e.getMessage());
            execution.setCompletedAt(Instant.now());
            executionRepository.save(execution);
        }

        return execution;
    }

    @Transactional
    public WorkflowExecution retryExecution(UUID executionId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        WorkflowExecution execution = executionRepository.findByIdAndOrganizationId(executionId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowExecution", executionId));

        if (execution.getStatus() != WorkflowExecution.Status.FAILED) {
            throw new ApiException("Cannot retry an execution with status " + execution.getStatus() + ". Only FAILED executions can be retried.",
                    HttpStatus.CONFLICT, "EXECUTION_NOT_FAILED");
        }

        final UUID versionId = execution.getWorkflowVersionId();
        WorkflowVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowVersion", versionId));

        try {
            WorkflowGraph graph = objectMapper.readValue(version.getGraphDefinitionJson(), WorkflowGraph.class);
            List<WorkflowNodeExecution> nodeExecs = nodeExecutionRepository.findByWorkflowExecutionIdOrderByCreatedAtAsc(execution.getId());

            WorkflowNodeExecution failedNodeExec = nodeExecs.stream()
                    .filter(ne -> ne.getStatus() == WorkflowNodeExecution.Status.FAILED)
                    .reduce((first, second) -> second)
                    .orElse(null);

            WorkflowNode targetNode = null;
            if (failedNodeExec != null) {
                targetNode = graph.findNode(failedNodeExec.getNodeId());
            }
            if (targetNode == null) {
                targetNode = graph.getNodes().stream().filter(n -> n.getType() == NodeType.START).findFirst().orElse(null);
            }

            if (targetNode == null) {
                throw new ApiException("Cannot determine retry node in workflow graph", HttpStatus.INTERNAL_SERVER_ERROR, "CORRUPT_WORKFLOW_GRAPH");
            }

            execution.setStatus(WorkflowExecution.Status.RUNNING);
            execution.setErrorCode(null);
            execution.setErrorMessage(null);
            execution.setCompletedAt(null);
            executionRepository.save(execution);

            auditService.recordSystemEvent(orgId, "WORKFLOW_RETRY_INITIATED", "WORKFLOW_EXECUTION",
                    execution.getId().toString(), "FAILED", "RUNNING");

            executeNodeStep(execution, graph, targetNode, buildHydratedContext(execution));
            return execution;
        } catch (Exception e) {
            log.error("Failed to retry execution {}: {}", executionId, e.getMessage(), e);
            throw new ApiException("Failed to retry execution: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR, "RETRY_FAILED");
        }
    }

    @Transactional
    public WorkflowExecution replayExecution(UUID executionId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        WorkflowExecution execution = executionRepository.findByIdAndOrganizationId(executionId, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("WorkflowExecution", executionId));

        auditService.recordSystemEvent(orgId, "WORKFLOW_REPLAY_REQUESTED", "WORKFLOW_EXECUTION",
                execution.getId().toString(), execution.getStatus().name(), "REPLAY");

        return startWorkflow(execution.getWorkflowDefinitionId(), execution.getBusinessReferenceId());
    }

    @Transactional
    public WorkflowDefinition seedDefaultWorkflowForOrganization(UUID organizationId, UUID createdBy) {
        WorkflowDefinition def = new WorkflowDefinition(
                organizationId,
                "Standard Accounts Payable Pipeline",
                "Automated intake, AI extraction, deterministic checks, PO matching, human approval, and export.",
                createdBy
        );
        def.setStatus("ACTIVE");
        def = definitionRepository.save(def);

        JsonNode allChecksConfig = objectMapper.createObjectNode().set("rules", objectMapper.createArrayNode()
                .add(objectMapper.createObjectNode().put("field", "validationStatus").put("operator", "EQUALS").put("value", "PASSED"))
                .add(objectMapper.createObjectNode().put("field", "poMatchOutcome").put("operator", "EQUALS").put("value", "MATCHED")));
        JsonNode approvalThresholdConfig = objectMapper.createObjectNode().set("rules", objectMapper.createArrayNode()
                .add(objectMapper.createObjectNode().put("field", "currency").put("operator", "EQUALS").put("value", "USD"))
                .add(objectMapper.createObjectNode().put("field", "totalAmount").put("operator", "LESS_THAN_OR_EQUAL").put("value", "$approvalThresholdAmount")));
        JsonNode autoExportConfig = objectMapper.createObjectNode().set("rules", objectMapper.createArrayNode()
                .add(objectMapper.createObjectNode().put("field", "autoExportApproved").put("operator", "EQUALS").put("value", "true")));
        JsonNode automaticApprovalConfig = objectMapper.createObjectNode().put("autoApprove", true);

        List<WorkflowNode> nodes = List.of(
                new WorkflowNode("start-1", NodeType.START, "Start Intake", null),
                new WorkflowNode("extract-1", NodeType.AI_EXTRACTION, "AI Invoice Extraction", null),
                new WorkflowNode("validate-1", NodeType.VALIDATE_INVOICE, "Deterministic Validation", null),
                new WorkflowNode("match-po-1", NodeType.MATCH_PURCHASE_ORDER, "Match Purchase Order", null),
                new WorkflowNode("check-rules-1", NodeType.CONDITION, "All Checks Passed?", allChecksConfig),
                new WorkflowNode("post-review-check-1", NodeType.CONDITION, "Review Checks Passed?", allChecksConfig),
                new WorkflowNode("approval-route-1", NodeType.CONDITION, "Below Approval Threshold?", approvalThresholdConfig),
                new WorkflowNode("auto-approval-1", NodeType.APPROVAL, "Automatic Approval", automaticApprovalConfig),
                new WorkflowNode("approval-1", NodeType.APPROVAL, "Human Approval Task", null),
                new WorkflowNode("review-1", NodeType.MANUAL_REVIEW, "Operator Manual Review", null),
                new WorkflowNode("export-route-1", NodeType.CONDITION, "Automatic Export Enabled?", autoExportConfig),
                new WorkflowNode("export-1", NodeType.EXPORT_INVOICE, "Export Invoice", null),
                new WorkflowNode("end-1", NodeType.END, "End Pipeline", null)
        );

        List<WorkflowEdge> edges = List.of(
                new WorkflowEdge("start-1", "extract-1"),
                new WorkflowEdge("extract-1", "validate-1"),
                new WorkflowEdge("validate-1", "match-po-1"),
                new WorkflowEdge("match-po-1", "check-rules-1"),
                new WorkflowEdge("check-rules-1", "approval-route-1", "TRUE"),
                new WorkflowEdge("check-rules-1", "review-1", "FALSE"),
                new WorkflowEdge("review-1", "post-review-check-1"),
                new WorkflowEdge("post-review-check-1", "approval-route-1", "TRUE"),
                new WorkflowEdge("post-review-check-1", "approval-1", "FALSE"),
                new WorkflowEdge("approval-route-1", "auto-approval-1", "TRUE"),
                new WorkflowEdge("approval-route-1", "approval-1", "FALSE"),
                new WorkflowEdge("auto-approval-1", "export-route-1"),
                new WorkflowEdge("approval-1", "export-route-1"),
                new WorkflowEdge("export-route-1", "export-1", "TRUE"),
                new WorkflowEdge("export-route-1", "end-1", "FALSE"),
                new WorkflowEdge("export-1", "end-1")
        );

        WorkflowGraph graph = new WorkflowGraph(nodes, edges);
        try {
            String json = objectMapper.writeValueAsString(graph);
            WorkflowValidationService.ValidationReport report = validationService != null
                    ? validationService.validate(graph)
                    : new WorkflowValidationService.ValidationReport(true, Collections.emptyList(), Collections.emptyList());
            String validationJson = objectMapper.writeValueAsString(report);
            WorkflowVersion version = new WorkflowVersion(def.getId(), 1, json, createdBy);
            version.setValidationResultJson(validationJson);
            versionRepository.save(version);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize default workflow graph", e);
        }

        return def;
    }
}
