package com.operationspilot.outbox.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "aggregate_type", nullable = false, length = 50)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, length = 100)
    private String aggregateId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OutboxEvent() {}

    public OutboxEvent(UUID id, String eventType, String aggregateType, String aggregateId, String payload) {
        this(id, null, eventType, aggregateType, aggregateId, payload);
    }

    public OutboxEvent(UUID id, UUID organizationId, String eventType, String aggregateType, String aggregateId, String payload) {
        this.id = id != null ? id : UUID.randomUUID();
        this.organizationId = organizationId;
        this.eventType = eventType;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.payload = payload;
        this.status = "PENDING";
        this.attemptCount = 0;
        this.nextAttemptAt = Instant.now();
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getEventType() { return eventType; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getPayload() { return payload; }
    public String getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getPublishedAt() { return publishedAt; }

    public void leaseForProcessing(Instant leaseUntil) {
        this.nextAttemptAt = leaseUntil;
        this.updatedAt = Instant.now();
    }

    public void markProcessed() {
        this.status = "PROCESSED";
        this.publishedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public void recordFailure(String error, Instant nextAttempt) {
        this.attemptCount++;
        this.errorMessage = error;
        this.lastError = error;
        this.nextAttemptAt = nextAttempt;
        if (this.attemptCount >= 5) {
            this.status = "FAILED";
        }
        this.updatedAt = Instant.now();
    }
}
