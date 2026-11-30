package com.mnotiass.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_attempts", indexes = {
    @Index(name = "idx_attempt_notif", columnList = "notificationId")
})
public class NotificationAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID notificationId;

    @Column(nullable = false)
    private int attemptNumber;

    @Column(nullable = false)
    private boolean success;

    @Column(nullable = false)
    private long latencyMs;

    @Column(length = 1000)
    private String errorMessage;

    @Column(nullable = false)
    private Instant executedAt = Instant.now();

    protected NotificationAttempt() {}

    public NotificationAttempt(UUID notificationId, int attemptNumber, boolean success, long latencyMs, String errorMessage) {
        this.notificationId = notificationId;
        this.attemptNumber = attemptNumber;
        this.success = success;
        this.latencyMs = latencyMs;
        this.errorMessage = errorMessage;
        this.executedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getNotificationId() { return notificationId; }
    public int getAttemptNumber() { return attemptNumber; }
    public boolean isSuccess() { return success; }
    public long getLatencyMs() { return latencyMs; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getExecutedAt() { return executedAt; }
}
