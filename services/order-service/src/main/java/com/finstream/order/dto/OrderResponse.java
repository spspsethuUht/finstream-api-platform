package com.finstream.order.dto;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
    UUID orderId,
    String customerId,
    BigDecimal amount,
    String currency,
    String status,
    Instant createdAt
) implements Serializable {}
