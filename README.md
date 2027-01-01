# FinStream API Platform

An event-driven, containerized financial order processing platform built with **Java 21**, **Spring Boot 3.3.5**, **Spring Cloud Gateway**, **Apache Kafka**, **Resilience4j**, **WebSocket (STOMP)**, **Redis**, **PostgreSQL**, **Docker Compose**, **GitHub Actions CI**, **Prometheus**, **Grafana**, and **Zipkin**.

---

## High-Level Architecture Diagram (Day 1 – Day 4)

```mermaid
flowchart LR
    Client["Client / Swagger UI / curl.exe"]

    subgraph CI["GitHub Actions CI (Day 4)"]
        GHA["Matrix Build Pipeline<br/>Java 21 • Maven Package<br/>All 4 Microservices"]
    end

    subgraph DockerNet["Docker Network: infra_default"]
        subgraph Services["Containerized Spring Boot Services (Day 2 – Day 4)"]
            GW["finstream-api-gateway :8080<br/>Spring Cloud Gateway<br/>Redis Rate Limiter (10/s, burst 20)"]
            OS["finstream-order-service :8081<br/>POST/GET /api/v1/orders<br/>Idempotency • JPA • Cache"]
            PS["finstream-payment-service :8082<br/>Kafka Consumer + Producer<br/>Resilience4j Retry & Circuit Breaker"]
            NS["finstream-notification-service :8083<br/>Kafka Consumer<br/>WebSocket STOMP (/ws)"]
        end

        subgraph Infra["Infrastructure Stack (Day 1)"]
            PG[("finstream-postgres :5432<br/>orders table + unique index")]
            RD[("finstream-redis :6379<br/>Idempotency • Cache • Rate Limit")]
            KF[["finstream-kafka :9092 / :29092<br/>orders.created.v1<br/>payments.completed.v1<br/>payments.failed.v1"]]

            subgraph Obs["Observability Stack"]
                ZP["Zipkin :9411<br/>Distributed Tracing"]
                PR["Prometheus :9090<br/>Metrics Scraper"]
                GF["Grafana :3001 → 3000<br/>Dashboards"]
            end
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
```

---

## Project Progress (Day 1 – Day 4)

### Day 1 — Local Infrastructure (Verified)
All 6 core backing containers are configured and running via Docker Compose (`infra/docker-compose.yml`):

| Container | Image | Port(s) | Purpose |
| :--- | :--- | :--- | :--- |
| `finstream-postgres` | `postgres:16-alpine` | `5432` | Primary relational database (`finstream`) |
| `finstream-redis` | `redis:7-alpine` | `6379` | Idempotency keys, response caching & gateway rate limiting |
| `finstream-kafka` | `confluentinc/cp-kafka:7.6.1` | `9092` (host) / `29092` (internal) | Event streaming broker (`orders.created.v1`, `payments.*.v1`) |
| `finstream-zipkin` | `openzipkin/zipkin:latest` | `9411` | Distributed tracing UI |
| `finstream-prometheus` | `prom/prometheus:latest` | `9090` | Metrics scraping & storage |
| `finstream-grafana` | `grafana/grafana:latest` | `3001` → `3000` | Dashboards & visualization (remapped to avoid host port `3000` conflict) |

### Day 2 — `order-service` & `api-gateway` (Completed)
* **`order-service` (`services/order-service`, Port `8081`)**
  * REST API endpoints:
    * `POST /api/v1/orders` — creates an order (`202 Accepted`), requires `Idempotency-Key` header.
    * `GET /api/v1/orders/{orderId}` — retrieves order details with Redis caching (`@Cacheable("orders")`).
  * **Idempotency Protection:** Uses Redis `SET IF NOT EXISTS` (`idempotency:<key>`, 24h TTL) plus a unique DB index on `idempotencyKey`.
  * **Event Publishing:** Publishes `OrderCreatedEvent` to Kafka topic `orders.created.v1` partitioned by `orderId`.
  * **Persistence:** Spring Data JPA / Hibernate (`ddl-auto: update`) backed by PostgreSQL.
  * **Observability & Docs:** Spring Boot Actuator (`/actuator/health`, `/actuator/prometheus`), Micrometer Brave + Zipkin tracing (`100%` sampling), and Swagger UI (`/swagger-ui.html`).
* **`api-gateway` (`services/api-gateway`, Port `8080`)**
  * Spring Cloud Gateway routing `/api/v1/orders/**` → `order-service` using `${ORDER_SERVICE_URI:http://localhost:8081}`.
  * Redis-backed `RequestRateLimiter` (`replenishRate: 10`, `burstCapacity: 20`) keyed by client IP.

### Day 3 — `payment-service` & `notification-service` (Completed)
* **`payment-service` (`services/payment-service`, Port `8082`)**
  * Consumes `orders.created.v1` via Spring Kafka (`@KafkaListener`) with `@RetryableTopic` and `@DltHandler` for Dead-Letter Topic handling.
  * Applies **Resilience4j** `@Retry` (`maxAttempts: 3`, `waitDuration: 500ms`) and `@CircuitBreaker` (`slidingWindowSize: 5`, `failureRateThreshold: 50%`, `waitDurationInOpenState: 10s`).
  * Publishes `PaymentProcessedEvent` to **`payments.completed.v1`** (amounts `<= 10,000`) or triggers fallback and publishes to **`payments.failed.v1`** (amounts `> 10,000`).
* **`notification-service` (`services/notification-service`, Port `8083`)**
  * Consumes both `payments.completed.v1` and `payments.failed.v1`.
  * Logs structured order notifications and broadcasts live updates to `/topic/orders` via **WebSocket STOMP** (`/ws` with SockJS).

### Day 4 — Containerization & CI/CD (Completed)
* **Multi-stage Dockerfiles** (`maven:3.9-eclipse-temurin-21-alpine` → `eclipse-temurin:21-jre-alpine`) added to all 4 microservices (`api-gateway`, `order-service`, `payment-service`, `notification-service`).
* **`docker-compose.services.yml`** runs all 4 services on the shared `infra_default` Docker network, overriding datasource, Redis, Kafka (`finstream-kafka:29092`), Zipkin, and Gateway route URI (`ORDER_SERVICE_URI`) via environment variables.
* **GitHub Actions CI (`.github/workflows/ci.yml`)** runs a matrix build (`mvn -B package -DskipTests`) across all 4 services on every push and pull request to `main`.

---

## Project Structure

```text
finstream-api-platform/
├── .github/
│   └── workflows/
│       └── ci.yml                  # GitHub Actions matrix CI pipeline
├── docs/
│   └── screenshots/                # Drop your PNG screenshots here
├── infra/
│   └── docker-compose.yml          # Day 1 infrastructure stack (6 containers)
├── monitoring/
│   └── prometheus.yml              # Prometheus scrape configuration
├── services/
│   ├── api-gateway/                # Port 8080 (Spring Cloud Gateway + Redis rate limiter)
│   │   ├── Dockerfile
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/gateway/ApiGatewayApplication.java
│   │       └── resources/application.yml
│   ├── order-service/              # Port 8081 (REST API, JPA, Redis cache, Kafka producer)
│   │   ├── Dockerfile
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/order/
│   │       │   ├── OrderServiceApplication.java
│   │       │   ├── controller/OrderController.java
│   │       │   ├── dto/{CreateOrderRequest,OrderResponse}.java
│   │       │   ├── entity/OrderEntity.java
│   │       │   ├── event/OrderCreatedEvent.java
│   │       │   ├── repository/OrderRepository.java
│   │       │   └── service/OrderService.java
│   │       └── resources/application.yml
│   ├── payment-service/            # Port 8082 (Kafka consumer, Resilience4j, DLT, producer)
│   │   ├── Dockerfile
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/payment/
│   │       │   ├── PaymentServiceApplication.java
│   │       │   ├── consumer/OrderCreatedConsumer.java
│   │       │   ├── event/{OrderCreatedEvent,PaymentProcessedEvent}.java
│   │       │   └── service/PaymentProcessorService.java
│   │       └── resources/application.yml
│   └── notification-service/       # Port 8083 (Kafka consumer, WebSocket STOMP)
│       ├── Dockerfile
│       ├── pom.xml
│       └── src/main/
│           ├── java/com/finstream/notification/
│           │   ├── NotificationServiceApplication.java
│           │   ├── config/WebSocketConfig.java
│           │   ├── consumer/PaymentNotificationConsumer.java
│           │   └── event/PaymentProcessedEvent.java
│           └── resources/application.yml
├── docker-compose.services.yml     # Day 4 microservices stack (4 containers)
├── .gitignore                      # Excludes **/target/, *.class, .idea/, *.iml
├── notes.md                        # Quick-reference runbook
└── README.md
```

---

## How to Run the Full Stack

### Option A: Docker Compose (Recommended — Full Containerized Stack)

#### 1. Start Infrastructure (WSL2)
```bash
cd /mnt/d/projects/finstream-api-platform/infra
docker compose up -d
docker ps
```

#### 2. Build & Start All 4 Microservices (WSL2)
```bash
cd /mnt/d/projects/finstream-api-platform
docker compose -f docker-compose.services.yml up -d --build
docker ps
```

### Option B: Run Locally Without Dockerizing Services (Windows PowerShell)

1. Start the 6 infra containers in WSL2 (`docker compose up -d` inside `infra/`).
2. Open **4 separate Windows PowerShell windows** and run one service per window:
   ```powershell
   # Terminal 1 — Order Service (8081)
   cd D:\Projects\finstream-api-platform\services\order-service
   mvn spring-boot:run

   # Terminal 2 — Payment Service (8082)
   cd D:\Projects\finstream-api-platform\services\payment-service
   mvn spring-boot:run

   # Terminal 3 — Notification Service (8083)
   cd D:\Projects\finstream-api-platform\services\notification-service
   mvn spring-boot:run

   # Terminal 4 — API Gateway (8080)
   cd D:\Projects\finstream-api-platform\services\api-gateway
   mvn spring-boot:run
   ```

---

## End-to-End Testing & Verified Outputs

> **Tip:** On Windows PowerShell, always use `curl.exe` with `--data-binary "@-"` instead of PowerShell's `curl` alias (`Invoke-WebRequest`).

### 1. Happy Path via `api-gateway` (`8080` → `8081` → Kafka → `8082` → `8083`)
```powershell
'{"customerId":"CUST-30001","amount":750.00,"currency":"USD"}' | curl.exe -i -X POST http://localhost:8080/api/v1/orders -H "Content-Type: application/json" -H "Idempotency-Key: 44444444-4444-4444-4444-444444444444" --data-binary "@-"
```
**Verified Response:**
```json
HTTP/1.1 202 Accepted
transfer-encoding: chunked
X-RateLimit-Remaining: 19
X-RateLimit-Requested-Tokens: 1
X-RateLimit-Burst-Capacity: 20
X-RateLimit-Replenish-Rate: 10
Content-Type: application/json
Date: Fri, 01 Jan 2027 16:02:18 GMT

{"orderId":"bab4ad32-0ac3-4d51-903e-d8dc8065d7d3","customerId":"CUST-30001","amount":750.00,"currency":"USD","status":"PENDING","createdAt":"2027-01-01T16:02:09.154218251Z"}
```
**Verified Container Logs:**
```text
# finstream-payment-service
Published PaymentProcessedEvent (COMPLETED) to payments.completed.v1 for orderId=bab4ad32-0ac3-4d51-903e-d8dc8065d7d3

# finstream-notification-service
NOTIFICATION -> Order bab4ad32-0ac3-4d51-903e-d8dc8065d7d3 | Customer CUST-30001 | Status: COMPLETED | Amount: 750.00 USD
```

### 2. Resilience4j Fallback Path (`FAILED` — amount `> 10,000`)
```powershell
'{"customerId":"CUST-20099","amount":15000.00,"currency":"USD"}' | curl.exe -i -X POST http://localhost:8080/api/v1/orders -H "Content-Type: application/json" -H "Idempotency-Key: 33333333-3333-3333-3333-333333333333" --data-binary "@-"
```
**Verified `notification-service` Log:**
```text
2026-12-30T20:46:15.968+05:30  INFO 13188 --- [notification-service] [ntainer#0-0-C-1] c.f.n.c.PaymentNotificationConsumer      : NOTIFICATION -> Order a458cd99-9ce0-4003-bfa6-b4b7e41c8394 | Customer CUST-20099 | Status: FAILED | Amount: 15000.00 USD
```

### 3. Redis-Cached Read (`GET`)
```powershell
curl.exe -i http://localhost:8081/api/v1/orders/bab4ad32-0ac3-4d51-903e-d8dc8065d7d3
```

### 4. Useful Verification Commands (WSL2)
```bash
docker ps -a --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"
docker logs --tail 20 finstream-api-gateway
docker logs --tail 20 finstream-payment-service
docker logs --tail 20 finstream-notification-service
```

---

## Service & Observability URLs

| Service / Tool | URL | Notes |
| :--- | :--- | :--- |
| **API Gateway** | `http://localhost:8080/api/v1/orders` | Routes to `order-service` with Redis rate limiting |
| **Order Service Swagger UI** | `http://localhost:8081/swagger-ui.html` | Interactive OpenAPI docs |
| **Order Service Health** | `http://localhost:8081/actuator/health` | Spring Boot Actuator |
| **Order Service Metrics** | `http://localhost:8081/actuator/prometheus` | Prometheus scrape endpoint |
| **Payment Service Health** | `http://localhost:8082/actuator/health` | Spring Boot Actuator |
| **Notification Service Health** | `http://localhost:8083/actuator/health` | Spring Boot Actuator |
| **Notification WebSocket** | `http://localhost:8083/ws` | STOMP endpoint (broadcasts to `/topic/orders`) |
| **Prometheus UI** | `http://localhost:9090` | Metrics query UI |
| **Grafana UI** | `http://localhost:3001` | Default login: `admin` / `admin` |
| **Zipkin UI** | `http://localhost:9411` | Distributed trace explorer (`100%` sampling) |

---

## Screenshots

> Add your screenshots to `docs/screenshots/` using the filenames below so they render automatically on GitHub:

### Order Created (`HTTP/1.1 202` via PowerShell `curl.exe`)
![Order Created Response](docs/screenshots/order-created-202.png)

### Notification Service (`FAILED` Fallback Log)
![Notification Service Failed Log](docs/screenshots/notification-failed-log.png)

### Docker Containers (`docker ps`)
![Docker Compose Services](docs/screenshots/docker-ps.png)

---

## Troubleshooting Notes (Lessons Learned)
1. **Grafana Port `3000` Conflict:** Remapped `3000:3000` → `3001:3000` in `infra/docker-compose.yml`.
2. **Duplicate `application.yml`:** Removed an accidental root-level `services/order-service/application.yml` that overrode `src/main/resources/application.yml` and caused a SnakeYAML parse error.
3. **WSL2 vs. Windows `localhost`:** Used `curl.exe` from Windows PowerShell with `--data-binary "@-"` to avoid PowerShell's `curl` alias quoting issues.
4. **Java Filename Mismatch:** Renamed `WebSocketMessageBrokerConfigurer.java` → `WebSocketConfig.java` in `notification-service` to match the public class declaration.
5. **Hibernate `Unable to determine Dialect`:** Resolved by starting Docker PostgreSQL (`docker compose up -d` in WSL2) before booting `order-service`.
6. **Spring Cloud Gateway `predicates must not be empty`:** Overriding `SPRING_CLOUD_GATEWAY_ROUTES_0_URI` wiped out the route's `predicates` list in Docker; fixed by using `${ORDER_SERVICE_URI:http://localhost:8081}` inside `application.yml` and passing `ORDER_SERVICE_URI` in `docker-compose.services.yml`.
