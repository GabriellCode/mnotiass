package com.mnotiass.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_events", indexes = {
    @Index(name = "idx_notif_status", columnList = "status"),
    @Index(name = "idx_notif_owner", columnList = "ownerUsername"),
    @Index(name = "idx_notif_created", columnList = "createdAt"),
    @Index(name = "idx_notif_idempotency", columnList = "idempotencyKey", unique = true)
})
public class NotificationEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 64)
    private String ownerUsername;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private NotificationChannel channel;

    @Column(nullable = false, length = 256)
    private String recipient;

    @Column(nullable = false, length = 200)
    private String subject;

    @Column(nullable = false, length = 4000)
    private String payload;

    @Column(length = 128, unique = true)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private NotificationStatus status = NotificationStatus.QUEUED;

    @Column(nullable = false)
    private int attemptCount = 0;

    @Column(nullable = false)
    private int maxAttempts = 3;

    /**
     * Simula falhas controladas para validacao de Retry e DLQ:
     * 0 = comportamento normal; N > 0 = falha nas primeiras N tentativas;
     * -1 = falha permanente (sempre falha ate ir para DLQ, ate ser reprocessado com reset).
     */
    @Column(nullable = false)
    private int simulatedFailuresRemaining = 0;

    @Column(length = 1000)
    private String lastError;

    @Column(nullable = false)
    private int reprocessCount = 0;

    private Instant nextRetryAt;
    private Instant deliveredAt;
    private Instant deadLetteredAt;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    protected NotificationEvent() {}

    public NotificationEvent(
            String ownerUsername,
            NotificationChannel channel,
            String recipient,
            String subject,
            String payload,
            String idempotencyKey,
            int maxAttempts,
            int simulatedFailuresRemaining
    ) {
        this.ownerUsername = ownerUsername;
        this.channel = channel;
        this.recipient = recipient;
        this.subject = subject;
        this.payload = payload;
        this.idempotencyKey = idempotencyKey;
        this.maxAttempts = maxAttempts;
        this.simulatedFailuresRemaining = simulatedFailuresRemaining;
        this.status = NotificationStatus.QUEUED;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() { return id; }
    public String getOwnerUsername() { return ownerUsername; }
    public NotificationChannel getChannel() { return channel; }
    public String getRecipient() { return recipient; }
    public String getSubject() { return subject; }
    public String getPayload() { return payload; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public NotificationStatus getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxAttempts() { return maxAttempts; }
    public int getSimulatedFailuresRemaining() { return simulatedFailuresRemaining; }
    public String getLastError() { return lastError; }
    public int getReprocessCount() { return reprocessCount; }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getDeadLetteredAt() { return deadLetteredAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void markProcessing() {
        this.status = NotificationStatus.PROCESSING;
        this.attemptCount++;
        this.updatedAt = Instant.now();
    }

    public void markDelivered() {
        this.status = NotificationStatus.DELIVERED;
        this.lastError = null;
        this.nextRetryAt = null;
        this.deliveredAt = Instant.now();
        this.updatedAt = this.deliveredAt;
    }

    public void markRetrying(String errorMessage, Instant nextRetryAt) {
        this.status = NotificationStatus.RETRYING;
        this.lastError = truncate(errorMessage, 950);
        this.nextRetryAt = nextRetryAt;
        this.updatedAt = Instant.now();
    }

    public void markDeadLettered(String errorMessage) {
        this.status = NotificationStatus.DLQ;
        this.lastError = truncate(errorMessage, 950);
        this.nextRetryAt = null;
        this.deadLetteredAt = Instant.now();
        this.updatedAt = this.deadLetteredAt;
    }

    public void prepareForReprocess(boolean clearSimulatedFailure, int newMaxAttempts) {
        this.status = NotificationStatus.REPROCESSING;
        this.attemptCount = 0;
        this.maxAttempts = newMaxAttempts;
        this.reprocessCount++;
        this.lastError = null;
        this.nextRetryAt = null;
        this.deadLetteredAt = null;
        if (clearSimulatedFailure) {
            this.simulatedFailuresRemaining = 0;
        }
        this.updatedAt = Instant.now();
    }

    public void decrementSimulatedFailure() {
        if (this.simulatedFailuresRemaining > 0) {
            this.simulatedFailuresRemaining--;
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
