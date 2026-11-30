package com.mnotiass.web.dto;

import java.util.Map;

public final class MetricsDtos {

    private MetricsDtos() {}

    public record EngineMetricsResponse(
            String brokerName,
            long totalNotifications,
            long queued,
            long processing,
            long retrying,
            long delivered,
            long dlq,
            long reprocessing,
            long brokerPendingMain,
            long brokerPendingRetry,
            Map<String, Long> securityCounters
    ) {}
}
