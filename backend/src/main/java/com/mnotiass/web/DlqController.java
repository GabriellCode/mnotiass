package com.mnotiass.web;

import com.mnotiass.service.NotificationService;
import com.mnotiass.web.dto.NotificationDtos;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/dlq")
@PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
public class DlqController {

    private final NotificationService notificationService;

    public DlqController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public ResponseEntity<Page<NotificationDtos.NotificationResponse>> listDlq(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        return ResponseEntity.ok(notificationService.listDlq(PageRequest.of(safePage, safeSize)));
    }

    @PostMapping("/{id}/reprocess")
    public ResponseEntity<NotificationDtos.NotificationResponse> reprocessSingle(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) NotificationDtos.ReprocessRequest request
    ) {
        return ResponseEntity.accepted().body(notificationService.reprocessSingleDlq(id, request));
    }

    @PostMapping("/reprocess-all")
    public ResponseEntity<NotificationDtos.BatchReprocessResponse> reprocessAll(
            @Valid @RequestBody(required = false) NotificationDtos.ReprocessRequest request
    ) {
        return ResponseEntity.accepted().body(notificationService.reprocessAllDlq(request));
    }
}
