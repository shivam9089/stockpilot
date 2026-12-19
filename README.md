# StockPilot

Inventory, POS and purchasing for small multi-store retailers: batch and expiry tracking, no overselling under concurrent checkouts, transfers between stores, automatic reorder, GST invoices and reports.

**Stack:** Java 25 · Spring Boot 4 · Hibernate 7 · PostgreSQL 18 · Flyway · Redis · Kafka · React 19 · TypeScript · Vite · TanStack Query · Tailwind

> 🚧 In progress: see [PLAN.md](PLAN.md) for the roadmap and [PROGRESS.md](PROGRESS.md) for current status.

## Run locally

Requires Java 25, Node 24 + pnpm, Docker.

```bash
docker compose up -d --wait
cd backend && ./mvnw spring-boot:run      # http://localhost:8080/api/docs
cd frontend && pnpm install && pnpm dev   # http://localhost:5173
```

Tests: `cd backend && ./mvnw verify` (uses Testcontainers, so Docker must be running).
