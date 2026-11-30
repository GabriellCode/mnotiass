package com.mnotiass.service;

import com.mnotiass.domain.NotificationEvent;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;

@Component
public class NotificationDispatcher {

    public static class DeliveryFailureException extends RuntimeException {
        private final boolean permanent;

        public DeliveryFailureException(String message, boolean permanent) {
            super(message);
            this.permanent = permanent;
        }

        public boolean isPermanent() {
            return permanent;
        }
    }

    public void dispatch(NotificationEvent event) {
        // Simula latencia baixa e realista de entrega externa (1ms a 8ms)
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // Falha permanente forcada (vai tentar ate esgotar retries e ir para DLQ)
        if (event.getSimulatedFailuresRemaining() < 0) {
            throw new DeliveryFailureException(
                    "HTTP 503 Service Unavailable - Provedor " + event.getChannel() + " rejeitou entrega continuamente",
                    false
            );
        }

        // Falha transitoria controlada (ex: falha 2 vezes e entrega na 3a)
        if (event.getSimulatedFailuresRemaining() > 0) {
            event.decrementSimulatedFailure();
            throw new DeliveryFailureException(
                    "Timeout transitorio no gateway " + event.getChannel() + " (tentativa " + event.getAttemptCount() + ")",
                    false
            );
        }

        // Validacao realista de erro permanente por destinatario invalido
        if (event.getRecipient() != null && event.getRecipient().toLowerCase().contains("bounce@")) {
            throw new DeliveryFailureException(
                    "SMTP 550 Hard Bounce - Caixa postal inexistente: " + event.getRecipient(),
                    true
            );
        }
    }
}
