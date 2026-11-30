package com.mnotiass.queue;

import java.io.Serializable;
import java.util.UUID;

public record NotificationMessage(
        UUID notificationId,
        int attempt,
        boolean reprocessed
) implements Serializable {}
