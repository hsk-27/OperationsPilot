package com.operationspilot.outbox.worker;

import com.operationspilot.outbox.consumer.DomainEventListener;
import com.operationspilot.outbox.domain.OutboxEvent;
import com.operationspilot.outbox.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

@Component
public class OutboxPollerWorker {

    private static final Logger log = LoggerFactory.getLogger(OutboxPollerWorker.class);

    private final OutboxEventRepository outboxEventRepository;
    private final List<DomainEventListener> eventListeners;
    private final OutboxEventDispatcher eventDispatcher;
    private final int batchSize;
    private TransactionTemplate transactionTemplate;

    public OutboxPollerWorker(OutboxEventRepository outboxEventRepository,
                              List<DomainEventListener> eventListeners,
                              OutboxEventDispatcher eventDispatcher,
                              @Value("${operationspilot.outbox.batch-size:50}") int batchSize) {
        this.outboxEventRepository = outboxEventRepository;
        this.eventListeners = eventListeners;
        this.eventDispatcher = eventDispatcher;
        this.batchSize = batchSize;
    }

    @Autowired(required = false)
    public void setTransactionTemplate(TransactionTemplate transactionTemplate) {
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(cron = "${operationspilot.outbox.worker-cron:*/10 * * * * *}")
    public void processOutboxBatch() {
        Instant now = Instant.now();
        List<OutboxEvent> events = transactionTemplate != null
                ? transactionTemplate.execute(status -> claimAndLeaseBatch(now))
                : claimWithoutLease(now);

        if (events == null || events.isEmpty()) {
            return;
        }

        log.info("Processing {} outbox events with per-event transaction isolation", events.size());
        for (OutboxEvent event : events) {
            eventDispatcher.dispatch(event, eventListeners);
        }
    }

    private List<OutboxEvent> claimAndLeaseBatch(Instant now) {
        List<OutboxEvent> claimed = claimWithoutLease(now);
        if (claimed != null && !claimed.isEmpty()) {
            Instant leaseUntil = now.plusSeconds(60);
            for (OutboxEvent event : claimed) {
                event.leaseForProcessing(leaseUntil);
            }
            outboxEventRepository.saveAll(claimed);
        }
        return claimed;
    }

    private List<OutboxEvent> claimWithoutLease(Instant now) {
        try {
            return outboxEventRepository.claimPendingEventsForProcessing(now, batchSize);
        } catch (Exception e) {
            return outboxEventRepository.findPendingEventsFallback(now, PageRequest.of(0, batchSize));
        }
    }
}
