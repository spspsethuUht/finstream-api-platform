package com.finstream.notification.consumer;

import com.finstream.notification.event.PaymentProcessedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
public class PaymentNotificationConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentNotificationConsumer.class);
    private final SimpMessagingTemplate messagingTemplate;

    public PaymentNotificationConsumer(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @KafkaListener(
            topics = {"${finstream.kafka.topic.payments-completed}", "${finstream.kafka.topic.payments-failed}"},
            groupId = "${spring.kafka.consumer.group-id}"
    )
    public void onPaymentEvent(PaymentProcessedEvent event) {
        log.info("NOTIFICATION -> Order {} | Customer {} | Status: {} | Amount: {} {}",
                event.orderId(), event.customerId(), event.status(), event.amount(), event.currency());

        // Broadcast live update to any connected WebSocket client subscribed to /topic/orders
        messagingTemplate.convertAndSend("/topic/orders", event);
    }
}