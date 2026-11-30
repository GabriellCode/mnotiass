package com.mnotiass.service;

import com.mnotiass.domain.SecurityAuditEvent;
import com.mnotiass.repository.SecurityAuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class SecurityAuditService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditService.class);

    private final SecurityAuditEventRepository repository;
    private final ConcurrentHashMap<String, Long> lastAuditTimeMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> liveCounters = new ConcurrentHashMap<>();

    public SecurityAuditService(SecurityAuditEventRepository repository) {
        this.repository = repository;
    }

    public void record(String eventType, String severity, String actor, String sourceIp, String resource, String detail) {
        liveCounters.computeIfAbsent(eventType, k -> new AtomicLong(0)).incrementAndGet();

        // Throttle DB writes for the same (eventType, sourceIp) during DDoS floods to protect the database
        String throttleKey = eventType + "|" + (sourceIp != null ? sourceIp : "unknown");
        long now = System.currentTimeMillis();
        Long prev = lastAuditTimeMs.get(throttleKey);
        boolean shouldPersist = !"RATE_LIMIT_EXCEEDED".equals(eventType) || prev == null || (now - prev) > 1000L;

        if (shouldPersist) {
            lastAuditTimeMs.put(throttleKey, now);
            try {
                repository.save(new SecurityAuditEvent(
                        eventType,
                        severity,
                        actor != null ? actor : "anonymous",
                        sourceIp != null ? sourceIp : "unknown",
                        truncate(resource, 250),
                        truncate(detail, 950)
                ));
            } catch (Exception ex) {
                log.warn("Failed to persist security audit event {}: {}", eventType, ex.getMessage());
            }
        }
        log.warn("[SECURITY][{}][{}] actor={} ip={} resource={} detail={}",
                severity, eventType, actor, sourceIp, resource, detail);
    }

    public Page<SecurityAuditEvent> listRecent(Pageable pageable) {
        return repository.findAllByOrderByOccurredAtDesc(pageable);
    }

    public Map<String, Long> getLiveSummary() {
        return Map.of(
                "idorBlocked", getCounter("IDOR_BLOCKED"),
                "invalidIdProbes", getCounter("INVALID_ID_PROBE"),
                "rateLimitExceeded", getCounter("RATE_LIMIT_EXCEEDED"),
                "payloadTooLarge", getCounter("PAYLOAD_TOO_LARGE"),
                "authFailures", getCounter("AUTH_FAILURE"),
                "privilegeEscalationBlocked", getCounter("PRIVILEGE_ESCALATION_BLOCKED")
        );
    }

    private long getCounter(String eventType) {
        AtomicLong live = liveCounters.get(eventType);
        long liveVal = live != null ? live.get() : 0L;
        return Math.max(liveVal, repository.countByEventType(eventType));
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
