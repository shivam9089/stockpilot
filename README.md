# StockPilot

Inventory, POS and purchasing for small multi-store retailers (pharmacies, grocers): batch and expiry tracking,
no overselling under concurrent checkouts, transfers between stores, automatic reorder, GST invoices and reports.

**Stack:** Java 25 · Spring Boot 4 · Hibernate 7 · PostgreSQL 18 · Flyway · Redis · Kafka · Spring Batch ·
React 19 · TypeScript · Vite · TanStack Query · Tailwind · Testcontainers · Playwright · k6 · Prometheus/Grafana

**Live demo:** https://stockpilot-ten-pi.vercel.app (API on Render's free plan: the first request after a quiet spell can take about a minute)

| Demo login | Password | Can do |
|---|---|---|
| `owner@stockpilot.demo` | `Demo@12345` | everything, all stores |
| `manager@stockpilot.demo` | `Demo@12345` | catalog, purchasing, transfers, reports for their stores |
| `cashier@stockpilot.demo` | `Demo@12345` | POS and stock lookups in their store |

The demo is a pharmacy chain with 3 stores, 300 products and 30 days of simulated sales.

| Dashboard | Point of sale |
|---|---|
| ![Dashboard with KPIs, 30-day sales chart and best sellers](docs/screenshots/dashboard.png) | ![POS bill with three items and split payment fields](docs/screenshots/pos.png) |
| **Reports** | **Dark mode** |
| ![Sales trend report with 7-day moving average](docs/screenshots/reports-trend.png) | ![Dashboard in dark mode](docs/screenshots/dashboard-dark.png) |

## What it does

- **Catalog:** products with pack sizes (variants), barcodes, HSN/GST rates, preferred suppliers; field-level
  change history (Hibernate Envers); CSV import of thousands of products as a restartable Spring Batch job.
- **Inventory:** per-store stock with batches and expiry dates (FEFO), an append-only stock ledger, stock
  adjustments with reasons, low-stock and expiry views.
- **POS:** barcode-first billing with split payments (cash/UPI/card), held bills that reserve stock for 15 min,
  returns, GST-inclusive pricing with CGST/SGST vs IGST, gapless invoice numbers per store and financial year, PDF invoices.
- **Purchasing:** purchase orders emailed to suppliers as PDF, partial deliveries in several batches, auto-drafted
  reorders every night.
- **Transfers** between stores with approve → dispatch → receive and shortfall tracking.
- **Alerts:** low stock, expiring and expired batches, ledger mismatches; emailed to owners and store managers.
- **Reports:** dashboard KPIs, sales trend with 7-day average, best sellers with ABC classes, slow movers and dead
  stock, stock value by category, store comparison; CSV export.
- **Multi-tenant** (one database, organisation id on every row) with three roles and per-store access.

## Architecture

A modular monolith: one Spring Boot app split by business module (`catalog`, `inventory`, `sales`, `purchasing`,
`transfer`, `alerts`, `reports`, `jobs` …), one React SPA.

```mermaid
flowchart LR
    web["React SPA<br/>(Vite, TanStack Query)"] -->|"/api/v1 · JWT"| api

    subgraph api["Spring Boot API (virtual threads)"]
        direction TB
        mods["catalog · inventory · sales · purchasing<br/>transfers · reports · alerts"]
        outbox["Outbox publisher"]
        handlers["Event handlers<br/>(alerts, cache eviction, emails)"]
        batch["Spring Batch<br/>nightly jobs · CSV import"]
    end

    mods -->|"same transaction"| pg[("PostgreSQL<br/>Flyway · ledger · outbox")]
    outbox -->|"FOR UPDATE SKIP LOCKED"| pg
    outbox --> kafka{{"Kafka<br/>(or inline mode)"}}
    kafka --> handlers
    handlers --> pg
    mods <-->|"report cache"| redis[("Redis")]
    handlers -->|"evict"| redis
    handlers --> smtp["SMTP"]
    batch --> pg
    api -.->|"/actuator/prometheus"| prom["Prometheus → Grafana"]
```

- **Writes** go through services into Postgres. Every stock change goes through one method
  (`InventoryService.post`), which writes ledger movements and batch quantities and updates the cached balance.
  It also writes an outbox event, all in one transaction.
- **Events** leave through a transactional outbox: a scheduled publisher sends committed rows to Kafka. Consumers
  are idempotent (`processed_events`), so at-least-once delivery is safe. Without a broker
  (`EVENTS_MODE=inline`, used for the free-tier demo) the same publisher hands rows straight to the handlers.
- **Reads** for lists are HQL/SQL projections into DTOs (no entity graphs leaving the service layer). Reports are
  native SQL with window functions, cached in Redis, and invalidated in batches by `stock.changed` events.

## How overselling is prevented

Two tills sell the last strip of the same medicine at the same moment. Exactly one sale may succeed.

1. **One conditional update reserves stock.** `UPDATE stock_levels SET reserved = reserved + :q WHERE … AND
   on_hand - reserved - (units in expired batches) >= :q`. If 0 rows change, there isn't enough stock. Postgres re-checks the
   `WHERE` against the committed row after waiting for the lock, so the loser sees the true balance
   (no read-then-write gap).
2. **The database has the last word:** `CHECK (reserved <= on_hand AND on_hand >= 0)`.
3. **No deadlocks on multi-line bills:** stock rows are always locked in variant-id order, and the invoice
   counter is locked last.
4. **Payment turns the reservation into ledger movements** that take the earliest-expiring batches first
   (FEFO) and skip expired ones. Allocations remember which batch each line used, so returns go back to those batches.
5. **Retries are safe:** checkout takes an `Idempotency-Key`. A repeated request (flaky shop Wi-Fi) replays the
   first response instead of selling twice.

This was measured, not assumed ([docs/PERFORMANCE.md](docs/PERFORMANCE.md)). Three strategies sit behind one
interface. With 32 threads on one hot item, **optimistic locking failed 68% of checkouts** with stock still on
the shelf. Pessimistic (`FOR UPDATE`) and the conditional update sold everything, and the conditional update was
fastest (483 vs 461 vs 401 requests/s). `ConcurrencyTests` runs 100 threads against the last 10 units in every
build. Afterwards it checks: exactly 10 sold, `on_hand = Σ batches = Σ ledger`, and gapless invoice numbers.

## Engineering decisions

| Decision | Why |
|---|---|
| Conditional `UPDATE` for reservations, `@Version` for catalog edits | Measured: optimistic locking collapses on hot rows, but suits rarely-contended ones. |
| Append-only ledger + cached balance | Auditable history and a single-row read for "how many are there". Reconciled nightly. |
| `@TenantId` on one schema | Simple operations at this scale, and Hibernate filters every query by tenant. Tests try to read across tenants. |
| Transactional outbox | No dual write: an event exists only if its change was committed. |
| `open-in-view=false` + query-count tests | An N+1 query fails CI instead of slowing production. |
| Flyway + `ddl-auto=validate` | The schema is reviewed SQL. Hibernate only checks it. |
| Partial index found with `EXPLAIN ANALYZE` | Report queries went from 40–92 ms to 1–8 ms on 370k orders. |
| Redis report cache with stale-while-revalidate + bulkhead | Under load, dashboard p95 went from 1.04 s to 58 ms and checkout p95 from 625 ms to 83 ms. |
| Problem Details (RFC 9457) with stable `code`s | The UI switches on `code`, never on message text. |
| Modular monolith | Module boundaries without distributed-system costs. |

## Testing

- **Backend:** JUnit + Testcontainers (real Postgres, Kafka, Redis). Integration tests cover each module, plus:
  concurrency races, tenant isolation, idempotency, query counts and outbox delivery. JaCoCo: 94% of lines.
- **RBAC matrix** (`RbacMatrixTests`): every endpoint is classified as public / any role / manager / owner. The test checks
  this against the live mappings and calls each endpoint as each role. A new endpoint fails CI until it's classified.
- **E2E** (Playwright, `frontend/e2e`): register → supplier and product → purchase order received → POS sale →
  the sale in reports and stock, against the real API.
- **Load** (k6, `docs/perf`): checkout + stock list + dashboard at 150 checkouts/s on a 370k-order database.

CI runs all of it on every pull request (`.github/workflows/ci.yml`).

## Run locally

Requires Java 25, Node 24 + pnpm, Docker.

```bash
docker compose up -d --wait               # Postgres, Redis, Kafka, Mailpit (http://localhost:8025)
cd backend && ./mvnw spring-boot:run      # API on :8080, docs at http://localhost:8080/api/docs
cd frontend && pnpm install && pnpm dev   # http://localhost:5173
```

Demo data: `cd backend && ./mvnw -q package -DskipTests && java -jar target/backend-*.jar --spring.profiles.active=seed --app.seed.reset=true`

- Tests: `cd backend && ./mvnw verify` (Docker must be running) · `cd frontend && pnpm e2e` (API running)
- Metrics: `docker compose --profile observability up -d` → Grafana on http://localhost:3001
- Container: `docker build -t stockpilot-api backend`
- Deploy: [docs/DEPLOY.md](docs/DEPLOY.md)

## Repository

```
backend/    Spring Boot API: one package per module, Flyway migrations in src/main/resources/db/migration
frontend/   React SPA: features/<module>, Playwright tests in e2e/
docs/       PERFORMANCE.md (benchmarks, load tests), DEPLOY.md, perf/ (k6 + SQL scripts and results)
observability/  Prometheus config and the Grafana dashboard
```
