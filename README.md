# FinStream API Platform

An event-driven, cloud-native financial order processing platform built with **Java 21**, **Spring Boot 3.3.5**, **Spring Cloud Gateway**, **Apache Kafka**, **Resilience4j**, **WebSocket (STOMP)**, **Redis**, **PostgreSQL**, **Prometheus**, **Grafana**, and **Zipkin**.

---

## Architecture Diagram (Day 1 – Day 3)

```mermaid
flowchart LR
    Client["Client / Swagger UI / curl.exe"]

    subgraph Services["Spring Boot Microservices (Windows Host)"]
        GW["api-gateway :8080<br/>Spring Cloud Gateway<br/>Rate Limiter (10/s, burst 20)"]
        OS["order-service :8081<br/>POST/GET /api/v1/orders<br/>Idempotency • JPA • Cache"]
        PS["payment-service :8082<br/>Kafka Consumer + Producer<br/>Resilience4j Retry & Circuit Breaker"]
        NS["notification-service :8083<br/>Kafka Consumer<br/>WebSocket STOMP (/ws)"]
    end

    subgraph Infra["Docker Compose Infrastructure (Day 1)"]
        PG[("finstream-postgres :5432<br/>orders table + unique index")]
        RD[("finstream-redis :6379<br/>Idempotency • Cache • Rate Limit")]
        KF[["finstream-kafka :9092<br/>orders.created.v1<br/>payments.completed.v1<br/>payments.failed.v1<br/>orders.created.v1-dlt"]]

        subgraph Obs["Observability Stack"]
            ZP["Zipkin :9411<br/>Distributed Tracing"]
            PR["Prometheus :9090<br/>Metrics Scraper"]
            GF["Grafana :3001 → 3000<br/>Dashboards"]
        end
    end

    Client -->|"HTTP + Idempotency-Key"| GW
    GW -->|"Token bucket check"| RD
    GW -->|"Route /api/v1/orders/**"| OS

    OS -->|"1. SETNX idempotency:<key><br/>Cache GET orders"| RD
    OS -->|"2. Persist PENDING order"| PG
    OS -->|"3. Publish OrderCreatedEvent"| KF

    KF -->|"Consume orders.created.v1"| PS
    PS -->|"4a. <= 10,000 → COMPLETED"| KF
    PS -->|"4b. > 10,000 → Fallback FAILED"| KF

    KF -->|"Consume payments.completed/failed"| NS
    NS -->|"5. Broadcast /topic/orders"| Client

    OS -.->|"Traces (100%)"| ZP
    PS -.->|"Traces (100%)"| ZP
    PR -.->|"Scrape /actuator/prometheus"| OS
    PR -.->|"Scrape /actuator/prometheus"| PS
    PR -.->|"Scrape /actuator/prometheus"| NS
    GF -.->|"Query metrics"| PR
