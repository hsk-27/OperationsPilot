package com.operationspilot.outbox.worker;

import com.operationspilot.outbox.consumer.DomainEventListener;
import com.operationspilot.outbox.domain.OutboxEvent;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Component
public class OutboxPollerWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxPollerWorker.class);

    private final OutboxEventRepository outboxEventRepository;
    private final List<DomainEventListener> eventListeners;
    private final OutboxEventDispatcher eventDispatcher;
    private final int batchSize;

    public OutboxPollerWorker(OutboxEventRepository outboxEventRepository,
                              List<DomainEventListener> eventListeners,
                              OutboxEventDispatcher eventDispatcher,
                              @Value("${operationspilot.outbox.batch-size:50}") int batchSize) {
        this.outboxEventRepository = outboxEventRepository;
        this.eventListeners = eventListeners;
        this.eventDispatcher = eventDispatcher;
        this.batchSize = batchSize;
    }

    @Scheduled(cron = "${operationspilot.outbox.worker-cron:*/10 * * * * *}")
    public void processOutboxBatch() {
        Instant now = Instant.now();
        List<OutboxEvent> events;

        try {
            events = outboxEventRepository.claimPendingEventsForProcessing(now, batchSize);
        } catch (Exception e) {
            events = outboxEventRepository.findPendingEventsFallback(now, PageRequest.of(0, batchSize));
        }

        if (events == null || events.isEmpty()) {
            return;
        }

        log.info("Processing {} outbox events with per-event transaction isolation", events.size());
        for (OutboxEvent event : events) {
            eventDispatcher.dispatch(event, eventListeners);
        }
    }
}
