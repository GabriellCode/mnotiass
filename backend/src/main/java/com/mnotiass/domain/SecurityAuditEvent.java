package com.mnotiass.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "security_audit_events", indexes = {
    @Index(name = "idx_sec_event_time", columnList = "occurredAt"),
    @Index(name = "idx_sec_event_type", columnList = "eventType")
})
public class SecurityAuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 64)
    private String eventType; // IDOR_BLOCKED, RATE_LIMIT_EXCEEDED, INVALID_ID_PROBE, AUTH_FAILURE, PAYLOAD_TOO_LARGE

    @Column(nullable = false, length = 16)
    private String severity; // INFO, WARN, HIGH, CRITICAL

    @Column(length = 64)
    private String actorUsername;

    @Column(length = 128)
    private String sourceIp;

    @Column(length = 256)
    private String targetResource;

    @Column(length = 1000)
    private String detail;

    @Column(nullable = false)
    private Instant occurredAt = Instant.now();

    protected SecurityAuditEvent() {}

    public SecurityAuditEvent(String eventType, String severity, String actorUsername, String sourceIp, String targetResource, String detail) {
        this.eventType = eventType;
        this.severity = severity;
        this.actorUsername = actorUsername;
        this.sourceIp = sourceIp;
        this.targetResource = targetResource;
        this.detail = detail;
        this.occurredAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public String getSeverity() { return severity; }
    public String getActorUsername() { return actorUsername; }
    public String getSourceIp() { return sourceIp; }
    public String getTargetResource() { return targetResource; }
    public String getDetail() { return detail; }
    public Instant getOccurredAt() { return occurredAt; }
}
