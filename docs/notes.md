# FinStream API Platform — Development & Runbook Notes

> **Repository:** `D:\Projects\finstream-api-platform`  
> **Stack:** Java 21, Spring Boot 3.3.5, Spring Cloud Gateway, Apache Kafka, Resilience4j, WebSocket (STOMP), Redis, PostgreSQL, Prometheus, Grafana, Zipkin

---

## 1. Directory Tree

```text
finstream-api-platform/
├── docs/
│   └── screenshots/                # Drop your screenshots here
├── infra/
│   └── docker-compose.yml          # Postgres, Redis, Kafka, Zipkin, Prometheus, Grafana
├── monitoring/
│   └── prometheus.yml              # Prometheus scrape configuration
├── services/
│   ├── api-gateway/                # Port 8080 (Spring Cloud Gateway + Redis rate limiter)
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/gateway/ApiGatewayApplication.java
│   │       └── resources/application.yml
│   ├── order-service/              # Port 8081 (REST API, JPA, Redis cache, Kafka producer)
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
│   │   ├── pom.xml
│   │   └── src/main/
│   │       ├── java/com/finstream/payment/
│   │       │   ├── PaymentServiceApplication.java
│   │       │   ├── consumer/OrderCreatedConsumer.java
│   │       │   ├── event/{OrderCreatedEvent,PaymentProcessedEvent}.java
│   │       │   └── service/PaymentProcessorService.java
│   │       └── resources/application.yml
│   └── notification-service/       # Port 8083 (Kafka consumer, WebSocket STOMP)
│       ├── pom.xml
│       └── src/main/
│           ├── java/com/finstream/notification/
│           │   ├── NotificationServiceApplication.java
│           │   ├── config/WebSocketConfig.java
│           │   ├── consumer/PaymentNotificationConsumer.java
│           │   └── event/PaymentProcessedEvent.java
│           └── resources/application.yml
├── .gitignore                      # Excludes **/target/, *.class, .idea/, *.iml
├── notes.md                        # Quick-reference runbook (this file)
└── README.md
```

---

## 2. How to Run Locally

### Step 1: Start Infrastructure (WSL2 / Docker)
Open your **WSL2 terminal** and bring up the 6 backing containers:

```bash
cd /mnt/d/projects/finstream-api-platform/infra
docker compose up -d
docker ps
```

Confirm these containers are `Up`:
| Container | Image | Port(s) | Purpose |
| :--- | :--- | :--- | :--- |
| `finstream-postgres` | `postgres:16-alpine` | `5432` | Primary database (`finstream`) |
| `finstream-redis` | `redis:7-alpine` | `6379` | Idempotency keys, caching & rate limiting |
| `finstream-kafka` | `confluentinc/cp-kafka:7.6.1` | `9092` | Event broker (`orders.created.v1`, `payments.*.v1`) |
| `finstream-zipkin` | `openzipkin/zipkin:latest` | `9411` | Distributed tracing UI |
| `finstream-prometheus` | `prom/prometheus:latest` | `9090` | Metrics scraper |
| `finstream-grafana` | `grafana/grafana:latest` | `3001` → `3000` | Dashboards (remapped to avoid port `3000` conflict) |

### Step 2: Start All Microservices (Separate Windows PowerShell Terminals)
Open **4 separate Windows PowerShell windows** and run one service per window:

```powershell
# Terminal 1 — Order Service (Port 8081)
cd D:\Projects\finstream-api-platform\services\order-service
mvn spring-boot:run
```

```powershell
# Terminal 2 — Payment Service (Port 8082)
cd D:\Projects\finstream-api-platform\services\payment-service
mvn spring-boot:run
```

```powershell
# Terminal 3 — Notification Service (Port 8083)
cd D:\Projects\finstream-api-platform\services\notification-service
mvn spring-boot:run
```

```powershell
# Terminal 4 — API Gateway (Port 8080)
cd D:\Projects\finstream-api-platform\services\api-gateway
mvn spring-boot:run
```

> **Note:** Always run `curl.exe` (not the PowerShell `curl` alias) from **Windows PowerShell**, because the Spring Boot services bind to Windows `localhost` ports.

---

## 3. Testing & Verified Outputs

### Test 1: Happy Path (`COMPLETED` — amount `<= 10,000`)
```powershell
'{"customerId":"CUST-20099","amount":500.00,"currency":"USD"}' | curl.exe -i -X POST http://localhost:8081/api/v1/orders -H "Content-Type: application/json" -H "Idempotency-Key: 22222222-2222-2222-2222-222222222222" --data-binary "@-"
```

**Verified Response:**
```json
HTTP/1.1 202
Content-Type: application/json
Transfer-Encoding: chunked
Date: Wed, 30 Dec 2026 15:13:53 GMT

{"orderId":"60ad911b-89d3-400c-88be-7b13e40b4225","customerId":"CUST-20099","amount":500.00,"currency":"USD","status":"PENDING","createdAt":"2026-12-30T15:13:50.785050900Z"}
```

### Test 2: Idempotency Check (Duplicate `Idempotency-Key`)
Run the exact same `POST` command with the same `Idempotency-Key`.  
- Expected: Returns the **same `orderId`** (`60ad911b-89d3-400c-88be-7b13e40b4225`) without creating a duplicate row in PostgreSQL.

### Test 3: Resilience4j Fallback Path (`FAILED` — amount `> 10,000`)
```powershell
'{"customerId":"CUST-20099","amount":15000.00,"currency":"USD"}' | curl.exe -i -X POST http://localhost:8081/api/v1/orders -H "Content-Type: application/json" -H "Idempotency-Key: 33333333-3333-3333-3333-333333333333" --data-binary "@-"
```

**Verified `notification-service` Output:**
```text
2026-12-30T20:46:15.968+05:30  INFO 13188 --- [notification-service] [ntainer#0-0-C-1] c.f.n.c.PaymentNotificationConsumer      : NOTIFICATION -> Order a458cd99-9ce0-4003-bfa6-b4b7e41c8394 | Customer CUST-20099 | Status: FAILED | Amount: 15000.00 USD
```

### Test 4: Redis-Cached Read (`GET`)
```powershell
curl.exe -i http://localhost:8081/api/v1/orders/60ad911b-89d3-400c-88be-7b13e40b4225
```
(Call it twice — the second lookup is served directly from Redis.)

---

## 4. Service & Observability URLs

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

## 5. Quick Troubleshooting Reminders
1. **`Unable to determine Dialect without JDBC metadata`:** Start Docker PostgreSQL first (`docker compose up -d` in WSL2).
2. **`curl: (7) Failed to connect` in WSL2:** Run `curl.exe` from Windows PowerShell instead of WSL2 so `localhost` hits the Windows services directly.
3. **PowerShell JSON quoting errors:** Always use `curl.exe` with piped JSON and `--data-binary "@-"`.
4. **Java class/filename mismatch:** Ensure `WebSocketConfig.java` matches `public class WebSocketConfig`.
