# FinStream API Platform

An event-driven, cloud-native financial order processing platform built with **Java 21**, **Spring Boot 3.3.5**, **Spring Cloud Gateway**, **Apache Kafka**, **Redis**, **PostgreSQL**, **Prometheus**, **Grafana**, and **Zipkin**.

---

## Progress Summary

### Day 1 — Local Infrastructure (Verified)
All 6 core infrastructure containers are running via Docker Compose (`infra/docker-compose.yml`):

| Container | Image | Port(s) | Purpose |
| :--- | :--- | :--- | :--- |
| `finstream-postgres` | `postgres:16-alpine` | `5432` | Primary relational database (`finstream`) |
| `finstream-redis` | `redis:7-alpine` | `6379` | Idempotency keys, response caching & gateway rate limiting |
| `finstream-kafka` | `confluentinc/cp-kafka:7.6.1` | `9092` | Event streaming broker (`orders.created.v1`) |
| `finstream-zipkin` | `openzipkin/zipkin:latest` | `9411` | Distributed tracing UI |
| `finstream-prometheus` | `prom/prometheus:latest` | `9090` | Metrics scraping & storage |
| `finstream-grafana` | `grafana/grafana:latest` | `3001` → `3000` | Dashboards & visualization (remapped to avoid host port `3000` conflict) |

### Day 2 — Core Order Service & API Gateway (Completed)
* **`order-service` (`services/order-service`, Port `8081`)**
  * REST API endpoints:
    * `POST /api/v1/orders` — creates an order (`202 Accepted`), requires `Idempotency-Key` header.
    * `GET /api/v1/orders/{orderId}` — retrieves order details with Redis caching (`@Cacheable("orders")`).
  * **Idempotency Protection:** Uses Redis `SET IF NOT EXISTS` (`idempotency:<key>`, 24h TTL) plus a unique DB index on `idempotencyKey`.
  * **Event Publishing:** Publishes `OrderCreatedEvent` to Kafka topic `orders.created.v1` partitioned by `orderId`.
  * **Persistence:** Spring Data JPA / Hibernate (`ddl-auto: update`) backed by PostgreSQL.
  * **Observability & Docs:** Spring Boot Actuator (`/actuator/health`, `/actuator/prometheus`), Micrometer Brave + Zipkin tracing (`100%` sampling), and Swagger UI (`/swagger-ui.html`).
* **`api-gateway` (`services/api-gateway`, Port `8080`)**
  * Spring Cloud Gateway routing `/api/v1/orders/**` → `http://localhost:8081`.
  * Redis-backed `RequestRateLimiter` (`replenishRate: 10`, `burstCapacity: 20`) keyed by client IP.

---

## Project Structure

```text
finstream-api-platform/
├── infra/
│   └── docker-compose.yml
├── monitoring/
│   └── prometheus.yml
├── services/
│   ├── api-gateway/
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/gateway/ApiGatewayApplication.java
│   │       └── resources/application.yml
│   └── order-service/
│       ├── pom.xml
│       └── src/main/
│           ├── java/com/finstream/order/
│           │   ├── OrderServiceApplication.java
│           │   ├── controller/OrderController.java
│           │   ├── dto/{CreateOrderRequest,OrderResponse}.java
│           │   ├── entity/OrderEntity.java
│           │   ├── event/OrderCreatedEvent.java
│           │   ├── repository/OrderRepository.java
│           │   └── service/OrderService.java
│           └── resources/application.yml
└── README.md
