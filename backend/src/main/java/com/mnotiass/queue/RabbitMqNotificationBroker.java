package com.mnotiass.queue;

import com.mnotiass.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
@ConditionalOnProperty(name = "app.broker-mode", havingValue = "rabbitmq", matchIfMissing = true)
public class RabbitMqNotificationBroker implements NotificationBroker {

    private static final Logger log = LoggerFactory.getLogger(RabbitMqNotificationBroker.class);

    private final RabbitTemplate rabbitTemplate;
    private final AppProperties props;
    private final AtomicLong enqueuedCount = new AtomicLong(0);
    private final AtomicLong retryScheduledCount = new AtomicLong(0);

    public RabbitMqNotificationBroker(RabbitTemplate rabbitTemplate, AppProperties props) {
        this.rabbitTemplate = rabbitTemplate;
        this.props = props;
    }

    @Override
    public void enqueue(NotificationMessage message) {
        enqueuedCount.incrementAndGet();
        rabbitTemplate.convertAndSend(
                props.getQueue().getExchange(),
                props.getQueue().getMainRoutingKey(),
                message
        );
    }

    @Override
    public void scheduleRetry(NotificationMessage message, long delayMs) {
        retryScheduledCount.incrementAndGet();
        MessagePostProcessor ttlProcessor = amqpMessage -> {
            amqpMessage.getMessageProperties().setExpiration(String.valueOf(Math.max(100L, delayMs)));
            amqpMessage.getMessageProperties().setHeader("x-retry-attempt", message.attempt());
            return amqpMessage;
        };
        rabbitTemplate.convertAndSend(
                props.getQueue().getRetryExchange(),
                props.getQueue().getRetryRoutingKey(),
                message,
                ttlProcessor
        );
        log.debug("Scheduled RabbitMQ retry for notification {} with TTL {}ms", message.notificationId(), delayMs);
    }

    @Override
    public void sendToDlq(NotificationMessage message, String reason) {
        MessagePostProcessor dlqProcessor = amqpMessage -> {
            amqpMessage.getMessageProperties().setHeader("x-dlq-reason", reason);
            return amqpMessage;
        };
        rabbitTemplate.convertAndSend(
                props.getQueue().getDlqExchange(),
                props.getQueue().getDlqRoutingKey(),
                message,
                dlqProcessor
        );
        log.warn("Published notification {} to RabbitMQ DLQ: {}", message.notificationId(), reason);
    }

    @Override
    public long getPendingMainCount() {
        return enqueuedCount.get();
    }

    @Override
    public long getPendingRetryCount() {
        return retryScheduledCount.get();
    }

    @Override
    public String getBrokerName() {
        return "RabbitMQ (AMQP)";
    }
}
