package com.mnotiass.web;

import com.mnotiass.domain.SecurityAuditEvent;
import com.mnotiass.service.NotificationService;
import com.mnotiass.service.SecurityAuditService;
import com.mnotiass.web.dto.MetricsDtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class MonitoringController {

    private final NotificationService notificationService;
    private final SecurityAuditService auditService;

    public MonitoringController(NotificationService notificationService, SecurityAuditService auditService) {
        this.notificationService = notificationService;
        this.auditService = auditService;
    }

    @GetMapping("/metrics")
    public ResponseEntity<MetricsDtos.EngineMetricsResponse> metrics() {
        return ResponseEntity.ok(notificationService.getMetrics());
    }

    @GetMapping("/security/events")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<Page<SecurityAuditEvent>> securityEvents(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size
    ) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        return ResponseEntity.ok(auditService.listRecent(PageRequest.of(Math.max(0, page), safeSize)));
    }
}
