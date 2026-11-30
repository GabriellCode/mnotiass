package com.mnotiass.web.dto;

import com.mnotiass.domain.NotificationAttempt;
import com.mnotiass.domain.NotificationChannel;
import com.mnotiass.domain.NotificationEvent;
import com.mnotiass.domain.NotificationStatus;
import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class NotificationDtos {

    private NotificationDtos() {}

    public record CreateNotificationRequest(
            @NotNull(message = "Canal obrigatorio (EMAIL, SMS, WEBHOOK, PUSH)")
            NotificationChannel channel,

            @NotBlank(message = "Destinatario obrigatorio")
            @Size(max = 256)
            String recipient,

            @NotBlank(message = "Assunto obrigatorio")
            @Size(max = 200)
            String subject,

            @NotBlank(message = "Payload obrigatorio")
            @Size(max = 4000)
            String payload,

            @Size(max = 128)
            String idempotencyKey,

            @Min(1) @Max(10)
            Integer maxAttempts,

            /**
             * Controle de simulacao de falha para testes de retry e DLQ:
             * 0 = normal, 1..5 = falha transitoria N vezes, -1 = falha permanente ate DLQ
             */
            @Min(-1) @Max(10)
            Integer simulateFailures
    ) {}

    public record ReprocessRequest(
            Boolean clearSimulatedFailure,
            @Min(1) @Max(10)
            Integer maxAttempts
    ) {}

    public record AttemptResponse(
            UUID id,
            int attemptNumber,
            boolean success,
            long latencyMs,
            String errorMessage,
            Instant executedAt
    ) {
        public static AttemptResponse from(NotificationAttempt a) {
            return new AttemptResponse(
                    a.getId(),
                    a.getAttemptNumber(),
                    a.isSuccess(),
                    a.getLatencyMs(),
                    a.getErrorMessage(),
                    a.getExecutedAt()
            );
        }
    }

    public record NotificationResponse(
            UUID id,
            String ownerUsername,
            NotificationChannel channel,
            String recipient,
            String subject,
            String payload,
            String idempotencyKey,
            NotificationStatus status,
            int attemptCount,
            int maxAttempts,
            int simulatedFailuresRemaining,
            String lastError,
            int reprocessCount,
            Instant nextRetryAt,
            Instant deliveredAt,
            Instant deadLetteredAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static NotificationResponse from(NotificationEvent e) {
            return new NotificationResponse(
                    e.getId(),
                    e.getOwnerUsername(),
                    e.getChannel(),
                    e.getRecipient(),
                    e.getSubject(),
                    e.getPayload(),
                    e.getIdempotencyKey(),
                    e.getStatus(),
                    e.getAttemptCount(),
                    e.getMaxAttempts(),
                    e.getSimulatedFailuresRemaining(),
                    e.getLastError(),
                    e.getReprocessCount(),
                    e.getNextRetryAt(),
                    e.getDeliveredAt(),
                    e.getDeadLetteredAt(),
                    e.getCreatedAt(),
                    e.getUpdatedAt()
            );
        }
    }

    public record NotificationDetailResponse(
            NotificationResponse notification,
            List<AttemptResponse> attempts
    ) {}

    public record BatchReprocessResponse(
            int reprocessedCount,
            List<UUID> reprocessedIds
    ) {}
}
