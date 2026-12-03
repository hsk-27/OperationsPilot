package com.operationspilot.outbox.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.outbox.domain.OutboxEvent;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent publishEvent(String eventType, String aggregateType, String aggregateId, Object payload) {
        String jsonPayload;
        try {
            jsonPayload = payload instanceof String s ? s : objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            jsonPayload = "{\"error\": \"Failed to serialize payload\"}";
        }

        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(),
                TenantContext.getCurrentTenant(),
                eventType,
                aggregateType,
                aggregateId,
                jsonPayload
        );
        return outboxEventRepository.save(event);
    }
}
