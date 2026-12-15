package com.operationspilot.audit.service;

import com.operationspilot.audit.domain.AuditLog;
import com.operationspilot.audit.entity.AuditEvent;
import com.operationspilot.audit.repository.AuditEventRepository;
import com.operationspilot.audit.repository.AuditLogRepository;
import com.operationspilot.common.response.PagedResponse;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.outbox.domain.OutboxEvent;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final AuditEventRepository auditEventRepository;
    private final OutboxEventRepository outboxEventRepository;

    @Autowired
    public AuditService(AuditLogRepository auditLogRepository,
                        AuditEventRepository auditEventRepository,
                        OutboxEventRepository outboxEventRepository) {
        this.auditLogRepository = auditLogRepository;
        this.auditEventRepository = auditEventRepository;
        this.outboxEventRepository = outboxEventRepository;
    }

    public AuditService(AuditEventRepository auditEventRepository,
                        OutboxEventRepository outboxEventRepository) {
        this(null, auditEventRepository, outboxEventRepository);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAction(UUID userId, String action, String resourceType, String resourceId, String details, String ipAddress) {
        if (auditLogRepository == null) {
            return;
        }
        AuditLog log = new AuditLog(
                UUID.randomUUID(),
                userId,
                action,
                resourceType,
                resourceId,
                details,
                ipAddress
        );
        auditLogRepository.save(log);
    }

    @Transactional(readOnly = true)
    public Page<AuditLog> getRecentLogs(Pageable pageable) {
        return auditLogRepository.findAllByOrderByCreatedAtDesc(pageable);
    }

    @Transactional
    public AuditEvent recordEvent(UUID actorUserId, String actorType, String action, String entityType,
                                  String entityId, String beforeState, String afterState) {
        UUID orgId = TenantContext.getCurrentTenant();
        if (orgId == null) {
            return null;
        }
        AuditEvent event = new AuditEvent(
                orgId,
                actorUserId,
                actorType != null ? actorType : "USER",
                action,
                entityType,
                entityId,
                beforeState,
                afterState,
                UUID.randomUUID().toString()
        );
        return auditEventRepository.save(event);
    }

    @Transactional
    public AuditEvent recordSystemEvent(UUID orgId, String action, String entityType, String entityId,
                                        String beforeState, String afterState) {
        AuditEvent event = new AuditEvent(
                orgId,
                null,
                "SYSTEM",
                action,
                entityType,
                entityId,
                beforeState,
                afterState,
                UUID.randomUUID().toString()
        );
        return auditEventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public List<AuditEvent> getAuditTrail(String entityId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        return auditEventRepository.findByOrganizationIdAndEntityIdOrderByCreatedAtDesc(orgId, entityId);
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditEvent> getAuditEvents(Pageable pageable) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Page<AuditEvent> page = auditEventRepository.findByOrganizationId(orgId, pageable);
        return PagedResponse.from(page);
    }

    @Transactional
    public void publishOutbox(String aggregateType, UUID aggregateId, String eventType, String payload) {
        UUID orgId = TenantContext.getCurrentTenant();
        if (orgId != null) {
            OutboxEvent event = new OutboxEvent(
                    UUID.randomUUID(),
                    orgId,
                    eventType,
                    aggregateType,
                    aggregateId.toString(),
                    payload != null ? payload : "{}"
            );
            outboxEventRepository.save(event);
        }
    }
}
