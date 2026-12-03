package com.operationspilot.outbox.consumer;

import com.operationspilot.outbox.domain.OutboxEvent;

public interface DomainEventListener {
    boolean canHandle(String eventType);
    void onEvent(OutboxEvent event);
}
