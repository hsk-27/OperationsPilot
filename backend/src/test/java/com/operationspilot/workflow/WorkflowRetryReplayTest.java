package com.operationspilot.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.audit.repository.AuditEventRepository;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import com.operationspilot.audit.service.AuditService;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.workflow.entity.*;
import com.operationspilot.workflow.model.NodeType;
import com.operationspilot.workflow.model.WorkflowEdge;
import com.operationspilot.workflow.model.WorkflowGraph;
import com.operationspilot.workflow.model.WorkflowNode;
import com.operationspilot.workflow.node.NodeExecutionResult;
import com.operationspilot.workflow.node.NodeExecutorRegistry;
import com.operationspilot.workflow.node.WorkflowNodeExecutor;
import com.operationspilot.workflow.repository.*;
import com.operationspilot.workflow.service.WorkflowEngineService;
import com.operationspilot.workflow.service.WorkflowValidationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class WorkflowRetryReplayTest {

    private WorkflowEngineService workflowEngineService;
    private final UUID tenantId = UUID.randomUUID();
    private final UUID invoiceId = UUID.randomUUID();
    private final UUID defId = UUID.randomUUID();
    private final UUID versionId = UUID.randomUUID();

    private final Map<UUID, WorkflowExecution> executionStore = new HashMap<>();
    private final Map<UUID, WorkflowNodeExecution> nodeExecutionStore = new HashMap<>();
    private final Map<UUID, WorkflowDefinition> defStore = new HashMap<>();
    private final Map<UUID, WorkflowVersion> versionStore = new HashMap<>();
    private final Map<UUID, Invoice> invoiceStore = new HashMap<>();

    private int executionAttemptCount = 0;
    private int mergeExecutionCount = 0;

    @BeforeEach
    public void setUp() throws Exception {
        TenantContext.setCurrentTenant(tenantId);
        executionStore.clear();
        nodeExecutionStore.clear();
        defStore.clear();
        versionStore.clear();
        invoiceStore.clear();
        executionAttemptCount = 0;
        mergeExecutionCount = 0;

        ObjectMapper mapper = new ObjectMapper();

        Invoice invoice = new Invoice(tenantId, "INV-RETRY-01", UUID.randomUUID());
        invoice.setId(invoiceId);
        invoiceStore.put(invoiceId, invoice);

        WorkflowDefinition def = new WorkflowDefinition(tenantId, "AP Retry Pipeline", "Testing retry", null);
        def.setId(defId);
        defStore.put(defId, def);

        List<WorkflowNode> nodes = List.of(
                new WorkflowNode("start-1", NodeType.START, "Start", null),
                new WorkflowNode("end-1", NodeType.END, "End", null)
        );
        WorkflowGraph graph = new WorkflowGraph(nodes, List.of(new com.operationspilot.workflow.model.WorkflowEdge("start-1", "end-1")));
        String graphJson = mapper.writeValueAsString(graph);

        WorkflowVersion version = new WorkflowVersion(defId, 1, graphJson, null);
        version.setId(versionId);
        versionStore.put(versionId, version);

        // Proxies
        WorkflowDefinitionRepository defRepo = (WorkflowDefinitionRepository) Proxy.newProxyInstance(
                WorkflowDefinitionRepository.class.getClassLoader(),
                new Class<?>[]{WorkflowDefinitionRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByIdAndOrganizationId".equals(name)) {
                        return Optional.ofNullable(defStore.get(args[0]));
                    }
                    if ("findByOrganizationIdAndStatus".equals(name)
                            || "findFirstByOrganizationIdAndStatusOrderByUpdatedAtDesc".equals(name)) {
                        return defStore.values().stream()
                                .filter(d -> tenantId.equals(d.getOrganizationId())
                                        && (args.length < 2 || String.valueOf(args[1]).equals(d.getStatus())))
                                .findFirst();
                    }
                    if ("save".equals(name)) {
                        WorkflowDefinition d = (WorkflowDefinition) args[0];
                        if (d.getId() == null) d.setId(UUID.randomUUID());
                        defStore.put(d.getId(), d);
                        return d;
                    }
                    return null;
                }
        );

        WorkflowVersionRepository versionRepo = (WorkflowVersionRepository) Proxy.newProxyInstance(
                WorkflowVersionRepository.class.getClassLoader(),
                new Class<?>[]{WorkflowVersionRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByWorkflowDefinitionIdOrderByVersionNumberDesc".equals(name)) {
                        UUID targetDefId = (UUID) args[0];
                        return versionStore.values().stream()
                                .filter(v -> targetDefId.equals(v.getWorkflowDefinitionId()))
                                .sorted(Comparator.comparing(WorkflowVersion::getVersionNumber).reversed())
                                .toList();
                    }
                    if ("findById".equals(name)) {
                        return Optional.ofNullable(versionStore.get(args[0]));
                    }
                    if ("save".equals(name)) {
                        WorkflowVersion v = (WorkflowVersion) args[0];
                        if (v.getId() == null) v.setId(UUID.randomUUID());
                        versionStore.put(v.getId(), v);
                        return v;
                    }
                    return null;
                }
        );

        WorkflowExecutionRepository execRepo = (WorkflowExecutionRepository) Proxy.newProxyInstance(
                WorkflowExecutionRepository.class.getClassLoader(),
                new Class<?>[]{WorkflowExecutionRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findById".equals(name) || "findByIdAndOrganizationId".equals(name)) {
                        return Optional.ofNullable(executionStore.get(args[0]));
                    }
                    if ("save".equals(name)) {
                        WorkflowExecution e = (WorkflowExecution) args[0];
                        if (e.getId() == null) e.setId(UUID.randomUUID());
                        executionStore.put(e.getId(), e);
                        return e;
                    }
                    return null;
                }
        );

        WorkflowNodeExecutionRepository nodeExecRepo = (WorkflowNodeExecutionRepository) Proxy.newProxyInstance(
                WorkflowNodeExecutionRepository.class.getClassLoader(),
                new Class<?>[]{WorkflowNodeExecutionRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByIdempotencyKey".equals(name)) {
                        String key = (String) args[0];
                        return nodeExecutionStore.values().stream()
                                .filter(ne -> key.equals(ne.getIdempotencyKey()))
                                .findFirst();
                    }
                    if ("findByWorkflowExecutionIdAndNodeIdOrderByAttemptNumberAsc".equals(name)) {
                        UUID execId = (UUID) args[0];
                        String nodeId = (String) args[1];
                        return nodeExecutionStore.values().stream()
                                .filter(ne -> execId.equals(ne.getWorkflowExecutionId()) && nodeId.equals(ne.getNodeId()))
                                .sorted(Comparator.comparing(WorkflowNodeExecution::getAttemptNumber))
                                .toList();
                    }
                    if ("findByWorkflowExecutionIdOrderByCreatedAtAsc".equals(name)) {
                        UUID execId = (UUID) args[0];
                        return nodeExecutionStore.values().stream()
                                .filter(ne -> execId.equals(ne.getWorkflowExecutionId()))
                                .toList();
                    }
                    if ("save".equals(name)) {
                        WorkflowNodeExecution ne = (WorkflowNodeExecution) args[0];
                        if (ne.getId() == null) ne.setId(UUID.randomUUID());
                        nodeExecutionStore.put(ne.getId(), ne);
                        return ne;
                    }
                    return null;
                }
        );

        InvoiceRepository invRepo = (InvoiceRepository) Proxy.newProxyInstance(
                InvoiceRepository.class.getClassLoader(),
                new Class<?>[]{InvoiceRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findById".equals(name) || "findByIdAndOrganizationId".equals(name)) {
                        return Optional.ofNullable(invoiceStore.get(args[0]));
                    }
                    if ("save".equals(name)) {
                        Invoice inv = (Invoice) args[0];
                        invoiceStore.put(inv.getId(), inv);
                        return inv;
                    }
                    return null;
                }
        );

        // Executors
        WorkflowNodeExecutor startExecutor = new WorkflowNodeExecutor() {
            @Override
            public NodeType supportedType() {
                return NodeType.START;
            }

            @Override
            public NodeExecutionResult execute(com.operationspilot.workflow.node.NodeExecutionContext context, com.fasterxml.jackson.databind.JsonNode configuration) {
                executionAttemptCount++;
                return NodeExecutionResult.completed("{\"start\":true}");
            }
        };

        WorkflowNodeExecutor endExecutor = new WorkflowNodeExecutor() {
            @Override
            public NodeType supportedType() {
                return NodeType.END;
            }

            @Override
            public NodeExecutionResult execute(com.operationspilot.workflow.node.NodeExecutionContext context, com.fasterxml.jackson.databind.JsonNode configuration) {
                return NodeExecutionResult.completed("{\"end\":true}");
            }
        };

        WorkflowNodeExecutor validateExecutor = new WorkflowNodeExecutor() {
            @Override
            public NodeType supportedType() {
                return NodeType.VALIDATE_INVOICE;
            }

            @Override
            public NodeExecutionResult execute(com.operationspilot.workflow.node.NodeExecutionContext context, com.fasterxml.jackson.databind.JsonNode configuration) {
                return NodeExecutionResult.completed("{\"valid\":true}");
            }
        };

        WorkflowNodeExecutor matchExecutor = new WorkflowNodeExecutor() {
            @Override
            public NodeType supportedType() {
                return NodeType.MATCH_PURCHASE_ORDER;
            }

            @Override
            public NodeExecutionResult execute(com.operationspilot.workflow.node.NodeExecutionContext context, com.fasterxml.jackson.databind.JsonNode configuration) {
                return NodeExecutionResult.completed("{\"matched\":true}");
            }
        };

        WorkflowNodeExecutor notifyExecutor = new WorkflowNodeExecutor() {
            @Override
            public NodeType supportedType() {
                return NodeType.NOTIFICATION;
            }

            @Override
            public NodeExecutionResult execute(com.operationspilot.workflow.node.NodeExecutionContext context, com.fasterxml.jackson.databind.JsonNode configuration) {
                mergeExecutionCount++;
                return NodeExecutionResult.completed("{\"notified\":true}");
            }
        };

        NodeExecutorRegistry registry = new NodeExecutorRegistry(List.of(startExecutor, validateExecutor, matchExecutor, notifyExecutor, endExecutor));

        AuditEventRepository aer = (AuditEventRepository) Proxy.newProxyInstance(
                AuditEventRepository.class.getClassLoader(), new Class<?>[]{AuditEventRepository.class}, (p, m, a) -> null);
        OutboxEventRepository oer = (OutboxEventRepository) Proxy.newProxyInstance(
                OutboxEventRepository.class.getClassLoader(), new Class<?>[]{OutboxEventRepository.class}, (p, m, a) -> null);
        AuditService auditService = new AuditService(aer, oer);

        WorkflowValidationService validationService = new WorkflowValidationService();

        workflowEngineService = new WorkflowEngineService(
                defRepo,
                versionRepo,
                execRepo,
                nodeExecRepo,
                invRepo,
                registry,
                validationService,
                auditService,
                mapper
        );
    }

    @AfterEach
    public void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Trigger workflow starts execution and advances to completed state")
    public void testStartWorkflow() {
        WorkflowExecution exec = workflowEngineService.startWorkflow(defId, invoiceId);
        assertNotNull(exec);
        assertEquals(WorkflowExecution.Status.COMPLETED, exec.getStatus());
        assertEquals(1, executionAttemptCount);
    }

    @Test
    @DisplayName("Retry failed execution resumes execution cleanly")
    public void testRetryExecution() {
        WorkflowExecution exec = new WorkflowExecution(tenantId, defId, versionId, "INVOICE", invoiceId);
        exec.setId(UUID.randomUUID());
        exec.setStatus(WorkflowExecution.Status.FAILED);
        exec.setErrorCode("TEMP_FAILURE");
        exec.setErrorMessage("External endpoint timeout");
        executionStore.put(exec.getId(), exec);

        WorkflowExecution retried = workflowEngineService.retryExecution(exec.getId());
        assertNotNull(retried);
        assertEquals(WorkflowExecution.Status.COMPLETED, retried.getStatus());
        assertNull(retried.getErrorCode());
        assertNull(retried.getErrorMessage());
    }

    @Test
    @DisplayName("Replay execution launches a fresh pipeline execution")
    public void testReplayExecution() {
        WorkflowExecution initial = workflowEngineService.startWorkflow(defId, invoiceId);
        assertNotNull(initial);

        WorkflowExecution replay = workflowEngineService.replayExecution(initial.getId());
        assertNotNull(replay);
        assertNotEquals(initial.getId(), replay.getId());
        assertEquals(WorkflowExecution.Status.COMPLETED, replay.getStatus());
    }

    @Test
    @DisplayName("Converging diamond DAG executes shared downstream nodes once without false cycle failure")
    public void testDiamondDagConvergenceExecutesCleanly() throws Exception {
        UUID diamondDefId = UUID.randomUUID();
        UUID diamondVersionId = UUID.randomUUID();

        WorkflowDefinition def = new WorkflowDefinition(tenantId, "Diamond DAG", "Converging branches", null);
        def.setId(diamondDefId);
        def.setStatus("ACTIVE");
        defStore.put(diamondDefId, def);

        WorkflowGraph diamondGraph = new WorkflowGraph(
                List.of(
                        new WorkflowNode("start-1", NodeType.START, "Start", null),
                        new WorkflowNode("val-1", NodeType.VALIDATE_INVOICE, "Validate", null),
                        new WorkflowNode("po-1", NodeType.MATCH_PURCHASE_ORDER, "Match PO", null),
                        new WorkflowNode("notify-1", NodeType.NOTIFICATION, "Notify Merge", null),
                        new WorkflowNode("end-1", NodeType.END, "End", null)
                ),
                List.of(
                        new WorkflowEdge("start-1", "val-1"),
                        new WorkflowEdge("start-1", "po-1"),
                        new WorkflowEdge("val-1", "notify-1"),
                        new WorkflowEdge("po-1", "notify-1"),
                        new WorkflowEdge("notify-1", "end-1")
                )
        );
        WorkflowVersion ver = new WorkflowVersion(diamondDefId, 1, new ObjectMapper().writeValueAsString(diamondGraph), null);
        ver.setId(diamondVersionId);
        versionStore.put(diamondVersionId, ver);

        WorkflowExecution exec = workflowEngineService.startWorkflow(diamondDefId, invoiceId);
        assertNotNull(exec);
        assertEquals(WorkflowExecution.Status.COMPLETED, exec.getStatus());
        assertEquals(1, mergeExecutionCount, "Shared diamond merge node should run once and not fail cycle detection");
    }
}
