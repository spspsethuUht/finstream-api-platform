# FinStream API Platform

An event-driven, cloud-native financial order processing platform built with **Java 21**, **Spring Boot 3.3.5**, **Spring Cloud Gateway**, **Apache Kafka**, **Redis**, **PostgreSQL**, **Prometheus**, **Grafana**, and **Zipkin**.

---

## Progress Summary

### Day 1 - Local Infrastructure (Verified)
All 6 core infrastructure containers are running via Docker Compose (`infra/docker-compose.yml`):

| Container | Image | Port(s) | Purpose |
| :--- | :--- | :--- | :--- |
| `finstream-postgres` | `postgres:16-alpine` | `5432` | Primary relational database (`finstream`) |
| `finstream-redis` | `redis:7-alpine` | `6379` | Idempotency keys, response caching & gateway rate limiting |
| `finstream-kafka` | `confluentinc/cp-kafka:7.6.1` | `9092` | Event streaming broker (`orders.created.v1`) |
| `finstream-zipkin` | `openzipkin/zipkin:latest` | `9411` | Distributed tracing UI |
| `finstream-prometheus` | `prom/prometheus:latest` | `9090` | Metrics scraping & storage |
| `finstream-grafana` | `grafana/grafana:latest` | `3001` 