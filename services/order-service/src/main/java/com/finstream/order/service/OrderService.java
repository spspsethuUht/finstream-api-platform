package com.finstream.order.service;

import com.finstream.order.dto.CreateOrderRequest;
import com.finstream.order.dto.OrderResponse;
import com.finstream.order.entity.OrderEntity;
import com.finstream.order.event.OrderCreatedEvent;
import com.finstream.order.repository.OrderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final StringRedisTemplate redisTemplate;
    private final String orderCreatedTopic;

    public OrderService(
            OrderRepository orderRepository,
            KafkaTemplate<String, Object> kafkaTemplate,
            StringRedisTemplate redisTemplate,
            @Value("${finstream.kafka.topic.orders-created}") String orderCreatedTopic) {
        this.orderRepository = orderRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.redisTemplate = redisTemplate;
        this.orderCreatedTopic = orderCreatedTopic;
    }

    @Transactional
    public OrderResponse createOrder(String idempotencyKey, CreateOrderRequest request) {
        String lockKey = "idempotency:" + idempotencyKey;
        Boolean isNew = redisTemplate.opsForValue().setIfAbsent(lockKey, "PROCESSING", Duration.ofHours(24));

        if (Boolean.FALSE.equals(isNew)) {
            return orderRepository.findByIdempotencyKey(idempotencyKey)
                    .map(this::toResponse)
                    .orElseThrow(() -> new IllegalStateException("Duplicate request currently processing"));
        }

        OrderEntity order = new OrderEntity(
                UUID.randomUUID(),
                idempotencyKey,
                request.customerId(),
                request.amount(),
                request.currency().toUpperCase(),
                "PENDING",
                Instant.now()
        );
        OrderEntity saved = orderRepository.save(order);

        OrderCreatedEvent event = new OrderCreatedEvent(
                saved.getId(), saved.getCustomerId(), saved.getAmount(), saved.getCurrency(), saved.getCreatedAt()
        );
        // Partitioned by orderId for strict per-order ordering
        kafkaTemplate.send(orderCreatedTopic, saved.getId().toString(), event);

        return toResponse(saved);
    }

    @Cacheable(value = "orders", key = "#orderId")
    public OrderResponse getOrderById(UUID orderId) {
        OrderEntity order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        return toResponse(order);
    }

    private OrderResponse toResponse(OrderEntity e) {
        return new OrderResponse(e.getId(), e.getCustomerId(), e.getAmount(), e.getCurrency(), e.getStatus(), e.getCreatedAt());
    }
}
