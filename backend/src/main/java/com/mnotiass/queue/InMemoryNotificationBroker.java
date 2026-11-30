package com.mnotiass.queue;

import com.mnotiass.config.AppProperties;
import com.mnotiass.service.NotificationProcessor;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(name = "app.broker-mode", havingValue = "in-memory")
public class InMemoryNotificationBroker implements NotificationBroker {

    private static final Logger log = LoggerFactory.getLogger(InMemoryNotificationBroker.class);

    private final BlockingQueue<NotificationMessage> mainQueue;
    private final ObjectProvider<NotificationProcessor> processorProvider;
    private final int workerCount;
    private final ScheduledExecutorService retryScheduler;
    private final ExecutorService workerPool;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicInteger pendingRetries = new AtomicInteger(0);

    public InMemoryNotificationBroker(AppProperties props, ObjectProvider<NotificationProcessor> processorProvider) {
        this.mainQueue = new ArrayBlockingQueue<>(props.getQueue().getInMemoryCapacity());
        this.workerCount = Math.max(2, props.getQueue().getInMemoryWorkers());
        this.processorProvider = processorProvider;
        this.retryScheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "notif-retry-scheduler");
            t.setDaemon(true);
            return t;
        });
        this.workerPool = Executors.newVirtualThreadPerTaskExecutor();
    }

    @PostConstruct
    public void startWorkers() {
        for (int i = 0; i < workerCount; i++) {
            final int workerId = i + 1;
            workerPool.submit(() -> runWorker(workerId));
        }
        log.info("Started {} virtual-thread notification workers (capacity={})", workerCount, mainQueue.remainingCapacity());
    }

    private void runWorker(int workerId) {
        while (running.get()) {
            try {
                NotificationMessage message = mainQueue.poll(250, TimeUnit.MILLISECONDS);
                if (message != null) {
                    processorProvider.getObject().process(message);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                log.error("Worker-{} encountered unexpected error: {}", workerId, ex.getMessage(), ex);
            }
        }
    }

    @Override
    public void enqueue(NotificationMessage message) {
        boolean offered = mainQueue.offer(message);
        if (!offered) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Fila principal atingiu capacidade maxima (backpressure ativo)"
            );
        }
    }

    @Override
    public void scheduleRetry(NotificationMessage message, long delayMs) {
        pendingRetries.incrementAndGet();
        retryScheduler.schedule(() -> {
            pendingRetries.decrementAndGet();
            if (running.get()) {
                boolean offered = mainQueue.offer(message);
                if (!offered) {
                    log.warn("Retry queue backpressure drop for notification {}", message.notificationId());
                }
            }
        }, Math.max(50L, delayMs), TimeUnit.MILLISECONDS);
    }

    @Override
    public void sendToDlq(NotificationMessage message, String reason) {
        log.warn("Notification {} routed to DLQ (in-memory broker). Reason: {}", message.notificationId(), reason);
    }

    @Override
    public long getPendingMainCount() {
        return mainQueue.size();
    }

    @Override
    public long getPendingRetryCount() {
        return pendingRetries.get();
    }

    @Override
    public String getBrokerName() {
        return "In-Memory Bounded Queue (Virtual Threads)";
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);
        retryScheduler.shutdownNow();
        workerPool.shutdownNow();
    }
}
