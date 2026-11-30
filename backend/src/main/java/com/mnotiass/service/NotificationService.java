package com.mnotiass.service;

import com.mnotiass.config.AppProperties;
import com.mnotiass.domain.NotificationEvent;
import com.mnotiass.domain.NotificationStatus;
import com.mnotiass.queue.NotificationBroker;
import com.mnotiass.queue.NotificationMessage;
import com.mnotiass.repository.NotificationAttemptRepository;
import com.mnotiass.repository.NotificationEventRepository;
import com.mnotiass.web.dto.MetricsDtos;
import com.mnotiass.web.dto.NotificationDtos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationService {

    private final NotificationEventRepository eventRepository;
    private final NotificationAttemptRepository attemptRepository;
    private final NotificationBroker broker;
    private final AppProperties props;
    private final SecurityAuditService auditService;

    public NotificationService(
            NotificationEventRepository eventRepository,
            NotificationAttemptRepository attemptRepository,
            NotificationBroker broker,
            AppProperties props,
            SecurityAuditService auditService
    ) {
        this.eventRepository = eventRepository;
        this.attemptRepository = attemptRepository;
        this.broker = broker;
        this.props = props;
        this.auditService = auditService;
    }

    public NotificationDtos.NotificationResponse enqueueNotification(
            NotificationDtos.CreateNotificationRequest req,
            String ownerUsername,
            String headerIdempotencyKey
    ) {
        String idemKey = (headerIdempotencyKey != null && !headerIdempotencyKey.isBlank())
                ? headerIdempotencyKey.trim()
                : (req.idempotencyKey() != null && !req.idempotencyKey().isBlank() ? req.idempotencyKey().trim() : null);

        if (idemKey != null) {
            var existing = eventRepository.findByIdempotencyKey(idemKey);
            if (existing.isPresent()) {
                NotificationEvent ev = existing.get();
                if (!ev.getOwnerUsername().equals(ownerUsername)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Chave de idempotencia ja utilizada");
                }
                return NotificationDtos.NotificationResponse.from(ev);
            }
        }

        int maxAttempts = req.maxAttempts() != null ? req.maxAttempts() : props.getRetry().getMaxAttempts();
        int simFailures = req.simulateFailures() != null ? req.simulateFailures() : 0;

        NotificationEvent saved = eventRepository.save(new NotificationEvent(
                ownerUsername,
                req.channel(),
                req.recipient().trim(),
                req.subject().trim(),
                req.payload(),
                idemKey,
                maxAttempts,
                simFailures
        ));

        broker.enqueue(new NotificationMessage(saved.getId(), 1, false));
        return NotificationDtos.NotificationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public Page<NotificationDtos.NotificationResponse> listNotifications(
            Authentication auth,
            NotificationStatus status,
            Pageable pageable
    ) {
        boolean isPrivileged = isAdminOrOperator(auth);
        Page<NotificationEvent> page;

        if (isPrivileged) {
            page = (status != null)
                    ? eventRepository.findByStatusOrderByCreatedAtDesc(status, pageable)
                    : eventRepository.findAll(pageable);
        } else {
            String owner = auth.getName();
            page = (status != null)
                    ? eventRepository.findByOwnerUsernameAndStatusOrderByCreatedAtDesc(owner, status, pageable)
                    : eventRepository.findByOwnerUsernameOrderByCreatedAtDesc(owner, pageable);
        }
        return page.map(NotificationDtos.NotificationResponse::from);
    }

    @Transactional(readOnly = true)
    public NotificationDtos.NotificationDetailResponse getNotificationById(
            UUID id,
            Authentication auth,
            String sourceIp
    ) {
        NotificationEvent event = eventRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notificacao nao encontrada"));

        // Protecao estrita contra IDOR / BOLA (ataque por ID)
        if (!isAdminOrOperator(auth) && !event.getOwnerUsername().equals(auth.getName())) {
            auditService.record(
                    "IDOR_BLOCKED",
                    "CRITICAL",
                    auth.getName(),
                    sourceIp,
                    "/api/notifications/" + id,
                    "Tentativa de acesso indevido a notificacao pertencente a outro usuario (" + event.getOwnerUsername() + ")"
            );
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Acesso negado: recurso pertence a outro proprietario");
        }

        var attempts = attemptRepository.findByNotificationIdOrderByExecutedAtAsc(id)
                .stream()
                .map(NotificationDtos.AttemptResponse::from)
                .toList();

        return new NotificationDtos.NotificationDetailResponse(
                NotificationDtos.NotificationResponse.from(event),
                attempts
        );
    }

    @Transactional(readOnly = true)
    public Page<NotificationDtos.NotificationResponse> listDlq(Pageable pageable) {
        return eventRepository.findByStatusOrderByCreatedAtDesc(NotificationStatus.DLQ, pageable)
                .map(NotificationDtos.NotificationResponse::from);
    }

    public NotificationDtos.NotificationResponse reprocessSingleDlq(
            UUID id,
            NotificationDtos.ReprocessRequest request
    ) {
        NotificationEvent event = eventRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notificacao nao encontrada na DLQ"));

        if (event.getStatus() != NotificationStatus.DLQ) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Somente notificacoes com status DLQ podem ser reprocessadas (status atual: " + event.getStatus() + ")"
            );
        }

        boolean clearSim = request == null || request.clearSimulatedFailure() == null || request.clearSimulatedFailure();
        int newMaxAttempts = (request != null && request.maxAttempts() != null)
                ? request.maxAttempts()
                : props.getRetry().getMaxAttempts();

        event.prepareForReprocess(clearSim, newMaxAttempts);
        NotificationEvent saved = eventRepository.save(event);

        broker.enqueue(new NotificationMessage(saved.getId(), 1, true));
        return NotificationDtos.NotificationResponse.from(saved);
    }

    public NotificationDtos.BatchReprocessResponse reprocessAllDlq(NotificationDtos.ReprocessRequest request) {
        List<NotificationEvent> dlqItems = eventRepository.findByStatus(NotificationStatus.DLQ);
        boolean clearSim = request == null || request.clearSimulatedFailure() == null || request.clearSimulatedFailure();
        int newMaxAttempts = (request != null && request.maxAttempts() != null)
                ? request.maxAttempts()
                : props.getRetry().getMaxAttempts();

        List<UUID> ids = new ArrayList<>();
        for (NotificationEvent event : dlqItems) {
            event.prepareForReprocess(clearSim, newMaxAttempts);
            eventRepository.save(event);
            broker.enqueue(new NotificationMessage(event.getId(), 1, true));
            ids.add(event.getId());
        }
        return new NotificationDtos.BatchReprocessResponse(ids.size(), ids);
    }

    @Transactional(readOnly = true)
    public MetricsDtos.EngineMetricsResponse getMetrics() {
        long queued = eventRepository.countByStatus(NotificationStatus.QUEUED);
        long processing = eventRepository.countByStatus(NotificationStatus.PROCESSING);
        long retrying = eventRepository.countByStatus(NotificationStatus.RETRYING);
        long delivered = eventRepository.countByStatus(NotificationStatus.DELIVERED);
        long dlq = eventRepository.countByStatus(NotificationStatus.DLQ);
        long reprocessing = eventRepository.countByStatus(NotificationStatus.REPROCESSING);

        return new MetricsDtos.EngineMetricsResponse(
                broker.getBrokerName(),
                queued + processing + retrying + delivered + dlq + reprocessing,
                queued,
                processing,
                retrying,
                delivered,
                dlq,
                reprocessing,
                broker.getPendingMainCount(),
                broker.getPendingRetryCount(),
                auditService.getLiveSummary()
        );
    }

    private boolean isAdminOrOperator(Authentication auth) {
        return auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_OPERATOR".equals(a.getAuthority()));
    }
}
