package com.mnotiass.service;

import com.mnotiass.config.AppProperties;
import com.mnotiass.domain.NotificationAttempt;
import com.mnotiass.domain.NotificationEvent;
import com.mnotiass.domain.NotificationStatus;
import com.mnotiass.queue.NotificationBroker;
import com.mnotiass.queue.NotificationMessage;
import com.mnotiass.repository.NotificationAttemptRepository;
import com.mnotiass.repository.NotificationEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Optional;

@Service
public class NotificationProcessor {

    private static final Logger log = LoggerFactory.getLogger(NotificationProcessor.class);

    private final NotificationEventRepository eventRepository;
    private final NotificationAttemptRepository attemptRepository;
    private final NotificationDispatcher dispatcher;
    private final NotificationBroker broker;
    private final AppProperties props;
    private final TransactionTemplate txTemplate;

    public NotificationProcessor(
            NotificationEventRepository eventRepository,
            NotificationAttemptRepository attemptRepository,
            NotificationDispatcher dispatcher,
            NotificationBroker broker,
            AppProperties props,
            TransactionTemplate txTemplate
    ) {
        this.eventRepository = eventRepository;
        this.attemptRepository = attemptRepository;
        this.dispatcher = dispatcher;
        this.broker = broker;
        this.props = props;
        this.txTemplate = txTemplate;
    }

    public void process(NotificationMessage message) {
        long startNanos = System.nanoTime();

        NotificationEvent event = txTemplate.execute(status -> {
            Optional<NotificationEvent> opt = eventRepository.findById(message.notificationId());
            if (opt.isEmpty()) {
                return null;
            }
            NotificationEvent ev = opt.get();
            if (ev.getStatus() == NotificationStatus.DELIVERED) {
                return null;
            }
            ev.markProcessing();
            return eventRepository.save(ev);
        });

        if (event == null) {
            return;
        }

        try {
            dispatcher.dispatch(event);
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);

            txTemplate.executeWithoutResult(status -> {
                event.markDelivered();
                eventRepository.save(event);
                attemptRepository.save(new NotificationAttempt(
                        event.getId(),
                        event.getAttemptCount(),
                        true,
                        latencyMs,
                        null
                ));
            });
        } catch (Exception ex) {
            long latencyMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
            boolean permanentFailure = (ex instanceof NotificationDispatcher.DeliveryFailureException dfe) && dfe.isPermanent();
            String errorMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();

            boolean shouldRetry = !permanentFailure && event.getAttemptCount() < event.getMaxAttempts();
            long delayMs = calculateBackoffMs(event.getAttemptCount());

            txTemplate.executeWithoutResult(status -> {
                if (shouldRetry) {
                    event.markRetrying(errorMsg, Instant.now().plusMillis(delayMs));
                } else {
                    event.markDeadLettered(errorMsg);
                }
                eventRepository.save(event);
                attemptRepository.save(new NotificationAttempt(
                        event.getId(),
                        event.getAttemptCount(),
                        false,
                        latencyMs,
                        errorMsg
                ));
            });

            if (shouldRetry) {
                log.debug("Notification {} failed attempt {}/{}. Scheduling retry in {}ms",
                        event.getId(), event.getAttemptCount(), event.getMaxAttempts(), delayMs);
                broker.scheduleRetry(
                        new NotificationMessage(event.getId(), event.getAttemptCount() + 1, message.reprocessed()),
                        delayMs
                );
            } else {
                log.warn("Notification {} exhausted retries ({}/{}). Sending to DLQ.",
                        event.getId(), event.getAttemptCount(), event.getMaxAttempts());
                broker.sendToDlq(
                        new NotificationMessage(event.getId(), event.getAttemptCount(), message.reprocessed()),
                        errorMsg
                );
            }
        }
    }

    private long calculateBackoffMs(int attemptCount) {
        long initial = props.getRetry().getInitialDelayMs();
        double mult = props.getRetry().getBackoffMultiplier();
        long max = props.getRetry().getMaxDelayMs();
        double computed = initial * Math.pow(mult, Math.max(0, attemptCount - 1));
        return Math.min(max, (long) computed);
    }
}
