package com.mnotiass.domain;

public enum NotificationStatus {
    QUEUED,
    PROCESSING,
    RETRYING,
    DELIVERED,
    DLQ,
    REPROCESSING
}
