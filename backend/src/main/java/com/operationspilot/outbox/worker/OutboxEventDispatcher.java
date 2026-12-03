package com.operationspilot.outbox.worker;

import com.operationspilot.common.metrics.OperationsMetrics;
import com.operationspilot.outbox.consumer.DomainEventListener;
import com.operationspilot.outbox.domain.OutboxEvent;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class OutboxEventDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OutboxEventDispatcher.class);

    private final OutboxEventRepository outboxEventRepository;
    private final OperationsMetrics metrics;

    public OutboxEventDispatcher(OutboxEventRepository outboxEventRepository, OperationsMetrics metrics) {
        this.outboxEventRepository = outboxEventRepository;
        this.metrics = metrics;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void dispatch(OutboxEvent event, List<DomainEventListener> listeners) {
        try {
            for (DomainEventListener listener : listeners) {
                if (listener.canHandle(event.getEventType())) {
                    listener.onEvent(event);
                }
            }
            event.markProcessed();
            outboxEventRepository.save(event);
            metrics.incrementOutboxProcessed();
        } catch (Exception ex) {
            log.error("Failed to process outbox event id: {}", event.getId(), ex);
            int backoffSeconds = (int) Math.pow(2, event.getAttemptCount()) * 5;
            event.recordFailure(ex.getMessage(), Instant.now().plusSeconds(backoffSeconds));
            outboxEventRepository.save(event);
            metrics.incrementOutboxFailed();
        }
    }
}
