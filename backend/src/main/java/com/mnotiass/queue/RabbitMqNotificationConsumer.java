package com.mnotiass.queue;

import com.mnotiass.service.NotificationProcessor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.broker-mode", havingValue = "rabbitmq", matchIfMissing = true)
public class RabbitMqNotificationConsumer {

    private final NotificationProcessor processor;

    public RabbitMqNotificationConsumer(NotificationProcessor processor) {
        this.processor = processor;
    }

    @RabbitListener(queues = "${app.queue.main-queue:notifications.queue}")
    public void onMessage(NotificationMessage message) {
        processor.process(message);
    }
}
