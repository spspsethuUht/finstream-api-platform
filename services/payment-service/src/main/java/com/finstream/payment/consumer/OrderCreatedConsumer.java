package com.finstream.payment.consumer;

import com.finstream.payment.event.OrderCreatedEvent;
import com.finstream.payment.service.PaymentProcessorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

@Component
public class OrderCreatedConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedConsumer.class);
    private final PaymentProcessorService paymentProcessorService;

    public OrderCreatedConsumer(PaymentProcessorService paymentProcessorService) {
        this.paymentProcessorService = paymentProcessorService;
    }

    @RetryableTopic(
            attempts = "2",
            backoff = @Backoff(delay = 1000)
    )
    @KafkaListener(topics = "${finstream.kafka.topic.orders-created}", groupId = "${spring.kafka.consumer.group-id}")
    public void onOrderCreated(OrderCreatedEvent event) {
        log.info("Received OrderCreatedEvent from Kafka: orderId={}", event.orderId());
        paymentProcessorService.processPayment(event);
    }

    @DltHandler
    public void handleDlt(OrderCreatedEvent event) {
        log.error("Order moved to Dead Letter Topic (DLT): orderId={}", event.orderId());
    }
}