package com.operationspilot.workflow.repository;

import com.operationspilot.workflow.entity.WorkflowNodeExecution;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WorkflowNodeExecutionRepository extends JpaRepository<WorkflowNodeExecution, UUID> {
    List<WorkflowNodeExecution> findByWorkflowExecutionIdOrderByCreatedAtAsc(UUID workflowExecutionId);
    Optional<WorkflowNodeExecution> findByIdempotencyKey(String idempotencyKey);
    List<WorkflowNodeExecution> findByWorkflowExecutionIdAndNodeIdOrderByAttemptNumberAsc(UUID workflowExecutionId, String nodeId);
}
