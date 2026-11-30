package com.mnotiass.queue;

import java.util.UUID;

public interface NotificationBroker {

    void enqueue(NotificationMessage message);

    void scheduleRetry(NotificationMessage message, long delayMs);

    void sendToDlq(NotificationMessage message, String reason);

    long getPendingMainCount();

    long getPendingRetryCount();

    String getBrokerName();
}
