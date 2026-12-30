package com.finstream.payment.service;

import com.finstream.payment.event.OrderCreatedEvent;
import com.finstream.payment.event.PaymentProcessedEvent;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class PaymentProcessorService {

    private static final Logger log = LoggerFactory.getLogger(PaymentProcessorService.class);
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final String completedTopic;
    private final String failedTopic;

    public PaymentProcessorService(
            KafkaTemplate<String, Object> kafkaTemplate,
            @Value("${finstream.kafka.topic.payments-completed}") String completedTopic,
            @Value("${finstream.kafka.topic.payments-failed}") String failedTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.completedTopic = completedTopic;
        this.failedTopic = failedTopic;
    }

    @Retry(name = "paymentGateway")
    @CircuitBreaker(name = "paymentGateway", fallbackMethod = "paymentFallback")
    public void processPayment(OrderCreatedEvent order) {
        log.info("Processing payment for orderId={}, amount={} {}", order.orderId(), order.amount(), order.currency());

        // Simulate a failure for amounts > 10,000 so you can test Resilience4j + DLT
        if (order.amount().compareTo(new BigDecimal("10000")) > 0) {
            throw new IllegalStateException("Amount exceeds single transaction limit: " + order.amount());
        }

        PaymentProcessedEvent event = new PaymentProcessedEvent(
                UUID.randomUUID(),
                order.orderId(),
                order.customerId(),
                order.amount(),
                order.currency(),
                "COMPLETED",
                "Payment authorized successfully",
                Instant.now()
        );
        kafkaTemplate.send(completedTopic, order.orderId().toString(), event);
        log.info("Published PaymentProcessedEvent (COMPLETED) to {} for orderId={}", completedTopic, order.orderId());
    }

    public void paymentFallback(OrderCreatedEvent order, Throwable ex) {
        log.warn("Payment fallback triggered for orderId={}: {}", order.orderId(), ex.getMessage());
        PaymentProcessedEvent failedEvent = new PaymentProcessedEvent(
                UUID.randomUUID(),
                order.orderId(),
                order.customerId(),
                order.amount(),
                order.currency(),
                "FAILED",
                ex.getMessage(),
                Instant.now()
        );
        kafkaTemplate.send(failedTopic, order.orderId().toString(), failedEvent);
    }
}