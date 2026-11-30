package com.mnotiass.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "app.broker-mode", havingValue = "rabbitmq", matchIfMissing = true)
public class RabbitMqConfig {

    @Bean
    public DirectExchange notificationExchange(AppProperties props) {
        return new DirectExchange(props.getQueue().getExchange(), true, false);
    }

    @Bean
    public DirectExchange retryExchange(AppProperties props) {
        return new DirectExchange(props.getQueue().getRetryExchange(), true, false);
    }

    @Bean
    public DirectExchange dlqExchange(AppProperties props) {
        return new DirectExchange(props.getQueue().getDlqExchange(), true, false);
    }

    @Bean
    public Queue mainNotificationQueue(AppProperties props) {
        return QueueBuilder.durable(props.getQueue().getMainQueue())
                .withArgument("x-dead-letter-exchange", props.getQueue().getDlqExchange())
                .withArgument("x-dead-letter-routing-key", props.getQueue().getDlqRoutingKey())
                .build();
    }

    @Bean
    public Queue retryNotificationQueue(AppProperties props) {
        return QueueBuilder.durable(props.getQueue().getRetryQueue())
                .withArgument("x-dead-letter-exchange", props.getQueue().getExchange())
                .withArgument("x-dead-letter-routing-key", props.getQueue().getMainRoutingKey())
                .build();
    }

    @Bean
    public Queue dlqNotificationQueue(AppProperties props) {
        return QueueBuilder.durable(props.getQueue().getDlqQueue()).build();
    }

    @Bean
    public Binding mainBinding(Queue mainNotificationQueue, DirectExchange notificationExchange, AppProperties props) {
        return BindingBuilder.bind(mainNotificationQueue)
                .to(notificationExchange)
                .with(props.getQueue().getMainRoutingKey());
    }

    @Bean
    public Binding retryBinding(Queue retryNotificationQueue, DirectExchange retryExchange, AppProperties props) {
        return BindingBuilder.bind(retryNotificationQueue)
                .to(retryExchange)
                .with(props.getQueue().getRetryRoutingKey());
    }

    @Bean
    public Binding dlqBinding(Queue dlqNotificationQueue, DirectExchange dlqExchange, AppProperties props) {
        return BindingBuilder.bind(dlqNotificationQueue)
                .to(dlqExchange)
                .with(props.getQueue().getDlqRoutingKey());
    }

    @Bean
    public MessageConverter jacksonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter jacksonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jacksonMessageConverter);
        return template;
    }
}
