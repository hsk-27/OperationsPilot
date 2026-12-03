package com.operationspilot.workflow.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.operationspilot.workflow.model.NodeType;

public interface WorkflowNodeExecutor {
    NodeType supportedType();
    NodeExecutionResult execute(NodeExecutionContext context, JsonNode configuration);
}
