package com.mnotiass.web;

import com.mnotiass.domain.NotificationStatus;
import com.mnotiass.service.NotificationService;
import com.mnotiass.web.dto.NotificationDtos;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @PostMapping
    public ResponseEntity<NotificationDtos.NotificationResponse> create(
            @Valid @RequestBody NotificationDtos.CreateNotificationRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication
    ) {
        var response = notificationService.enqueueNotification(request, authentication.getName(), idempotencyKey);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping
    public ResponseEntity<Page<NotificationDtos.NotificationResponse>> list(
            @RequestParam(required = false) NotificationStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication
    ) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        var pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(notificationService.listNotifications(authentication, status, pageable));
    }

    @GetMapping("/{id}")
    public ResponseEntity<NotificationDtos.NotificationDetailResponse> getById(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest request
    ) {
        return ResponseEntity.ok(notificationService.getNotificationById(id, authentication, request.getRemoteAddr()));
    }
}
