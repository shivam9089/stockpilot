# StockPilot: Inventory & Order Management for Multi-Store Retail (Spring Boot + Hibernate + React)

> Resume project #2 (Java track). Goal: production-grade, deployed, tested, documented.
> Target: ~8 weeks at ~2 hrs/day (faster if full-time).
> Different from DeskFlow on purpose: relational data, transactions, locking, batch jobs, events.

---

## 1. Product Overview

Small retailers with 2–10 outlets (pharmacies, kirana chains, hardware stores) often run stock in Excel or Tally. They oversell, lose track of expiring batches, and can't see or move stock across stores. StockPilot fixes that:

- A retailer **signs up** → becomes an **Organization** with an Owner, and creates **Stores** (outlets / warehouses).
- Owner invites **Managers** and **Cashiers** and assigns them to stores.
- **Catalog**: products → variants (SKU, barcode), categories, tax (GST) rates, reorder levels.
- **Stock** per store, tracked by **batch + expiry**. Every change is an immutable **stock movement** (the ledger).
- **POS / sales orders**: cashier sells; stock is **reserved** then **committed**, never oversold, even with concurrent checkouts.
- **Purchase orders** to suppliers with **partial receipts** (creates batches).
- **Stock transfers** between stores (requested → approved → in transit → received).
- **Alerts + automation**: low stock, near-expiry; nightly job drafts reorder POs.
- **Invoices** (GST PDF) and **reports** (stock valuation, sales by store, slow movers, expiry risk).

### Roles

| Role      | Who                  | Can do                                                            |
| --------- | -------------------- | ----------------------------------------------------------------- |
| `OWNER`   | Org creator          | Everything, all stores; users, settings, delete org               |
| `MANAGER` | Store manager        | Catalog, purchasing, transfers, adjustments, reports for **assigned stores** |
| `CASHIER` | Counter staff        | POS sales, returns, view stock for **assigned stores**            |

---

## 2. Tech Stack

| Layer           | Choice                                                        | Why (interview talking point)                              |
| --------------- | ------------------------------------------------------------- | ---------------------------------------------------------- |
| Language        | **Java 25** (LTS)                                             | Records, sealed types, pattern matching, virtual threads   |
| Framework       | **Spring Boot 4.2** (Spring 7)                                | Industry standard                                          |
| Build           | **Maven** (wrapper `./mvnw`)                                  | Most common in Java shops                                  |
| Persistence     | **Spring Data JPA + Hibernate 7**                             | Entities, relationships, locking, filters, Envers          |
| DB              | **PostgreSQL 18**                                             | Transactions, constraints, partial indexes, JSONB          |
| Migrations      | **Flyway**                                                    | Versioned schema; `ddl-auto=validate`                      |
| Validation      | **Jakarta Bean Validation**                                   | DTO records with annotations                               |
| Security        | **Spring Security** + JWT access (15m) + refresh (7d, httpOnly cookie, rotated) | Stateless auth, method security          |
| Multi-tenancy   | **Hibernate `@TenantId`** (discriminator column)              | Tenant isolation enforced by the ORM, not by memory        |
| Mapping         | **MapStruct**                                                 | Entity ↔ DTO without boilerplate                           |
| Audit           | **Hibernate Envers** + Spring Data auditing                   | Who changed what, when                                     |
| Cache / limits  | **Redis** (Spring Cache; rate limiting = Redis Lua fixed window) | Report caching, login limits                            |
| Events          | **Kafka** + **transactional outbox**                          | Reliable events without dual writes                        |
| Batch           | **Spring Batch**                                              | CSV import, nightly expiry/reorder jobs                    |
| Scheduling      | `@Scheduled` + **ShedLock**                                   | One run per cluster                                        |
| Email           | Spring Mail (Mailpit locally, Brevo SMTP in prod)             | Invites, alerts                                            |
| PDF             | **OpenPDF**                                                   | GST invoices                                               |
| API docs        | **springdoc-openapi** (`/api/docs`)                           | Recruiter can browse the API                               |
| Observability   | Actuator + Micrometer → Prometheus + Grafana                  | Metrics, health probes                                     |
| Testing         | **JUnit 5, Mockito, Testcontainers**, `@DataJpaTest`, `@WebMvcTest`; **Playwright** E2E | Real Postgres in tests  |
| Frontend        | **React 19 + Vite + TypeScript**                              | Modern standard                                            |
| Routing         | **React Router 7**                                            | Protected/role routes                                      |
| Server state    | **TanStack Query**                                            | Caching, optimistic updates                                |
| Client state    | **Zustand**                                                   | Auth/session, POS cart                                     |
| Forms           | **React Hook Form + Zod**                                     |                                                            |
| API types       | **openapi-typescript** generated from `/api/openapi.json`     | Same contract on both sides (Java's version of DeskFlow's shared Zod) |
| UI              | **Tailwind CSS 4 + shadcn/ui**                                |                                                            |
| Charts          | **Recharts**                                                  | Dashboard                                                  |
| DevOps          | Docker Compose, multi-stage Dockerfile, GitHub Actions        | CI: test + build both apps                                 |
| Deploy          | Web → **Vercel**; API → **Render/Koyeb** (Docker); DB → **Neon**; Redis → **Redis Cloud**; Kafka → **Aiven free** (or outbox-only mode) | Free tiers |

---

## 3. Architecture

```
              ┌──────────────────┐
              │ React (Vite)     │  Vercel
              └────────┬─────────┘
                       │ REST (axios, /api/v1)
              ┌────────▼──────────────────────────────┐
              │ Spring Boot API                        │  Render / Koyeb
              │ filters: requestId → JWT → rate limit  │
              │ controller → service (@Transactional)  │
              │ → repository (JPA/Hibernate)           │
              │ outbox poller → Kafka producer         │
              │ Kafka consumers: alerts, email         │
              │ Spring Batch jobs (ShedLock)           │
              └──┬──────────┬──────────────┬───────────┘
                 │          │              │
          ┌──────▼───┐ ┌────▼───┐   ┌──────▼──────┐
          │PostgreSQL│ │ Redis  │   │   Kafka     │
          │  (Neon)  │ │        │   │ (Aiven)     │
          └──────────┘ └────────┘   └─────────────┘
```

One deployable (modular monolith). Modules talk through services and domain events, not each other's repositories.

### Request pipeline
`RequestIdFilter` → `JwtAuthFilter` (sets `SecurityContext` + `TenantContext`) → rate limiter → controller (`@Valid` DTO) → service (`@Transactional`, `@PreAuthorize`, store-access check) → repository → `GlobalExceptionHandler` (Problem Details with `code` + `requestId`).

### Backend package pattern (`com.stockpilot.<module>`)
```
catalog/
  Product.java            # @Entity
  ProductRepository.java  # Spring Data + Specifications
  ProductService.java     # business rules, @Transactional
  ProductController.java  # REST, DTOs only
  dto/                    # request/response records
  ProductMapper.java      # MapStruct
```

---

## 4. Folder Structure

```
stockpilot/
├── backend/                       # Spring Boot (Maven)
│   ├── src/main/java/com/stockpilot/
│   │   ├── common/                # error, web, security, tenancy, outbox, util
│   │   ├── auth/  org/  store/  user/
│   │   ├── catalog/               # products, variants, categories, suppliers
│   │   ├── inventory/             # stock levels, batches, movements, adjustments
│   │   ├── sales/                 # orders, reservations, payments, returns, invoices
│   │   ├── purchasing/            # purchase orders, receipts
│   │   ├── transfer/              # stock transfers
│   │   ├── alerts/  jobs/  reports/
│   │   └── meta/
│   ├── src/main/resources/db/migration/   # Flyway V1__…sql
│   └── src/test/java/…            # unit, slice, Testcontainers integration
├── frontend/                      # React + Vite
│   └── src/{lib,components,features/<module>,pages}
├── docker-compose.yml             # postgres, redis, mailpit (+ kafka in Week 6)
├── docs/                          # ARCHITECTURE.md, PERFORMANCE.md, screenshots
├── PLAN.md  PROGRESS.md  README.md
└── .github/workflows/ci.yml
```

---

## 5. Data Model (PostgreSQL)

All tenant tables carry `org_id` (Hibernate `@TenantId`), `created_at`, `updated_at`, `created_by`. Money = `NUMERIC(12,2)` → `BigDecimal`. Quantities = `INTEGER` (smallest unit). IDs = `BIGINT` identity (sequence, `allocationSize` 50 for batching).

| Table | Key columns | Notes |
| --- | --- | --- |
| `organizations` | name, gstin, timezone, settings JSONB | tenant root |
| `stores` | org_id, code, name, type (`OUTLET`/`WAREHOUSE`), address, gstin | unique (org_id, code) |
| `users` | org_id, email citext, password_hash, name, role, active | email unique **platform-wide** (one login = one org) |
| `user_stores` | user_id, store_id | which stores a manager/cashier can touch |
| `refresh_tokens` | user_id, token_hash, family_id, expires_at, revoked_at | rotation + reuse detection |
| `invites` | org_id, email, role, store_ids, token_hash, expires_at | |
| `categories` | org_id, name, parent_id | tree |
| `suppliers` | org_id, name, gstin, phone, email, lead_time_days | |
| `products` | org_id, name, category_id, brand, hsn_code, gst_rate, tracks_expiry | |
| `product_variants` | product_id, sku citext, barcode, name, mrp, sell_price, cost_price, reorder_level, reorder_qty | unique (org_id, sku), (org_id, barcode) |
| `stock_levels` | store_id, variant_id, on_hand, reserved, **version** | unique (store_id, variant_id); `CHECK (reserved <= on_hand AND reserved >= 0)` |
| `batches` | store_id, variant_id, batch_no, expiry_date, qty_on_hand, cost_price, **version** | FEFO = order by expiry_date |
| `stock_movements` | store_id, variant_id, batch_id, qty_delta, type (`SALE`,`RETURN`,`PURCHASE_RECEIPT`,`TRANSFER_OUT`,`TRANSFER_IN`,`ADJUSTMENT`,`EXPIRY_WRITE_OFF`), ref_type, ref_id, created_by | **append-only ledger**; on_hand must equal the sum |
| `sales_orders` | store_id, number, status (`DRAFT`,`RESERVED`,`PAID`,`CANCELLED`,`RETURNED`), customer_name/phone, subtotal, tax_total, discount_total, grand_total, idempotency_key, **version** | per-store number sequence |
| `sales_order_lines` | order_id, variant_id, qty, unit_price, discount, gst_rate, tax_amount, line_total | |
| `sales_line_allocations` | line_id, batch_id, qty | which batches a line consumed (FEFO) |
| `payments` | order_id, method (`CASH`,`UPI`,`CARD`), amount, reference | |
| `purchase_orders` | store_id, supplier_id, number, status (`DRAFT`,`SENT`,`PARTIALLY_RECEIVED`,`RECEIVED`,`CANCELLED`), expected_date, auto_generated, **version** | |
| `purchase_order_lines` | po_id, variant_id, qty_ordered, qty_received, unit_cost | |
| `goods_receipts` / `goods_receipt_lines` | po_id, received_at; line: variant_id, batch_no, expiry, qty | creates batches + movements |
| `stock_transfers` | from_store_id, to_store_id, number, status (`REQUESTED`,`APPROVED`,`IN_TRANSIT`,`RECEIVED`,`REJECTED`,`CANCELLED`), **version** | |
| `stock_transfer_lines` | transfer_id, variant_id, batch_id, qty_sent, qty_received | |
| `stock_adjustments` | store_id, reason (`DAMAGE`,`THEFT`,`COUNT_CORRECTION`,`EXPIRED`), note, lines | needs manager |
| `alerts` | org_id, store_id, type (`LOW_STOCK`,`NEAR_EXPIRY`,`EXPIRED`), variant_id, batch_id, status, resolved_at | dedup with partial unique index on open alerts |
| `outbox_events` | aggregate_type, aggregate_id, event_type, payload JSONB, created_at, published_at | written in the same transaction as the change |
| `processed_events` | consumer, event_id | idempotent consumers |
| `*_aud`, `revinfo` | Envers | audit for products, variants, stock_levels, orders, POs, transfers |
| `shedlock`, `BATCH_*` | ShedLock, Spring Batch | |

---

## 6. API Endpoints (`/api/v1`)

**Auth:** `POST /auth/register` (org + owner + first store) · `POST /auth/login` · `POST /auth/refresh` · `POST /auth/logout` · `GET /auth/me` · `POST /auth/accept-invite` · `POST /auth/forgot-password` · `POST /auth/reset-password`

**Org, stores, users:** `GET/PATCH /org` · `GET/POST /stores` · `GET/PATCH /stores/{id}` · `GET /users` · `POST /invites` · `PATCH /users/{id}` (role, stores, active)

**Catalog:** `GET/POST /products` (filters: q, category, brand, lowStock; pageable) · `GET/PATCH/DELETE /products/{id}` · `POST /products/{id}/variants` · `PATCH /variants/{id}` · `GET /variants/lookup?barcode=` · `GET/POST /categories` · `GET/POST/PATCH /suppliers` · `POST /imports/products` (CSV → Spring Batch job) · `GET /imports/{jobId}`

**Inventory:** `GET /stores/{id}/stock` (pageable, filters) · `GET /stores/{id}/stock/{variantId}` (with batches) · `GET /stock/{variantId}/across-stores` · `GET /stores/{id}/movements` · `POST /stores/{id}/adjustments`

**Sales:** `POST /stores/{id}/orders` (header `Idempotency-Key`) · `POST /orders/{id}/lines` · `POST /orders/{id}/reserve` · `POST /orders/{id}/pay` · `POST /orders/{id}/cancel` · `POST /orders/{id}/returns` · `GET /orders` · `GET /orders/{id}` · `GET /orders/{id}/invoice.pdf`
(POS shortcut: `POST /stores/{id}/checkout` = create + reserve + pay in one transaction.)

**Purchasing:** `GET/POST /purchase-orders` · `PATCH /purchase-orders/{id}` · `POST /purchase-orders/{id}/send` · `POST /purchase-orders/{id}/receipts` · `POST /purchase-orders/{id}/cancel`

**Transfers:** `GET/POST /transfers` · `POST /transfers/{id}/approve|reject|dispatch|receive|cancel`

**Alerts & reports:** `GET /alerts` · `POST /alerts/{id}/resolve` · `GET /reports/dashboard?storeId&from&to` · `GET /reports/stock-valuation` · `GET /reports/sales` · `GET /reports/slow-movers` · `GET /reports/expiry-risk` · CSV export via `Accept: text/csv`

**Errors:** RFC 9457 Problem Details: `{ status, title, detail, code, requestId, fields? }`. Codes the UI cares about: `VALIDATION_FAILED`, `OUT_OF_STOCK`, `CONCURRENT_UPDATE`, `INVALID_STATE_TRANSITION`, `STORE_ACCESS_DENIED`, `DUPLICATE_SKU`, `IDEMPOTENCY_CONFLICT`.

---

## 7. RBAC: Permission Matrix

| Action | OWNER | MANAGER (own stores) | CASHIER (own stores) |
| --- | :-: | :-: | :-: |
| Org settings, users, invites | ✅ | – | – |
| Create/edit stores | ✅ | – | – |
| Catalog create/edit, CSV import | ✅ | ✅ | – |
| View stock | ✅ | ✅ | ✅ |
| POS sale, return (same day) | ✅ | ✅ | ✅ |
| Return after the same day, cancel paid order | ✅ | ✅ | – |
| Stock adjustment | ✅ | ✅ | – |
| Purchase orders, receipts | ✅ | ✅ | – |
| Request transfer | ✅ | ✅ (from or to own store) | – |
| Approve transfer | ✅ | ✅ (source store) | – |
| Reports | ✅ all | ✅ own stores | – |

Enforced by `@PreAuthorize` (role) + `StoreAccessService.check(storeId)` (assignment), with tests for each cell.

---

## 8. The Hard Parts (what interviewers will dig into)

### 8.1 Never oversell
- `stock_levels.version` → `@Version` optimistic locking. Reserve = `reserved += qty` only if `on_hand - reserved >= qty`.
- On `OptimisticLockException` → retry (Spring Retry, 3 attempts with jitter), then `409 CONCURRENT_UPDATE`.
- Compare with a **pessimistic** path (`@Lock(PESSIMISTIC_WRITE)` / `SELECT … FOR UPDATE`) and a **single conditional UPDATE** (`UPDATE … SET reserved = reserved + :q WHERE … AND on_hand - reserved >= :q`). Benchmark all three under contention; write the results up in `docs/PERFORMANCE.md`.
- DB `CHECK` constraint as the last line of defence.
- **Test:** 100 threads try to buy the last 10 units → exactly 10 succeed, on_hand never negative, ledger sums match.
- Lock rows in a fixed order (by variant id) → no deadlocks on multi-line orders.

### 8.2 FEFO batch allocation
Commit picks batches by earliest expiry (skip expired), splits a line across batches, records `sales_line_allocations` so returns go back to the right batch.

### 8.3 Ledger integrity
`stock_levels.on_hand` is a cached sum of `stock_movements`. A nightly reconciliation job checks they match and raises an alert if not.

### 8.4 Idempotent checkout
`Idempotency-Key` header stored on the order (unique per store). Same key + same body → same response; different body → `422 IDEMPOTENCY_CONFLICT`. Protects against double-clicks and network retries at the counter.

### 8.5 State machines
Orders, POs and transfers use an enum with an allowed-transitions map; an invalid move → `409 INVALID_STATE_TRANSITION`. Transfer: `dispatch` deducts at the source (TRANSFER_OUT), `receive` adds at the destination (TRANSFER_IN) with variance tracking.

### 8.6 Transactional outbox → Kafka
Service writes the business change + an `outbox_events` row in **one transaction**. A poller (`SELECT … FOR UPDATE SKIP LOCKED`) publishes to Kafka and marks it published. Consumers are idempotent (`processed_events`). No lost or phantom events, unlike calling `kafkaTemplate.send()` inside `@Transactional`.

### 8.7 Hibernate performance
`open-in-view=false`; every list endpoint has a test that asserts the **query count** (datasource-proxy) so N+1 can't creep back. `@EntityGraph`/fetch joins, DTO projections for reports, `@BatchSize`, JDBC batching for imports, second-level cache for categories/tax rates.

---

## 9. Background Jobs & Events

| Job / consumer | Trigger | Does |
| --- | --- | --- |
| `ProductImportJob` (Spring Batch) | CSV upload | chunked (500) reader → validator → writer; skip bad rows with an error report; restartable |
| `ExpiryScanJob` | nightly 02:00 (org timezone) | NEAR_EXPIRY (≤30 days) / EXPIRED alerts; optional auto write-off |
| `ReorderJob` | nightly 03:00 | variants below reorder level → draft PO per supplier (`auto_generated=true`) |
| `LedgerReconcileJob` | nightly | on_hand vs Σ movements |
| `ReservationExpiryJob` | every minute | release reservations on orders left in RESERVED for over 15 min |
| `OutboxPublisher` | every 1s | outbox → Kafka |
| `StockChangedConsumer` | `stock.changed` | low-stock alert (deduped) |
| `NotificationConsumer` | `alert.raised`, `po.sent`, `transfer.*` | email (Mailpit locally) |

ShedLock so only one instance runs each scheduled job.

---

## 10. Frontend Pages

| Route | Who | What |
| --- | --- | --- |
| `/login`, `/register`, `/accept-invite`, `/reset-password` | public | auth |
| `/` dashboard | owner/manager | KPI tiles, sales trend, top products, alerts, expiry risk |
| `/pos` | all | **keyboard-first checkout**: barcode/SKU search, cart (Zustand), discounts, payment split, print invoice; handles OUT_OF_STOCK / CONCURRENT_UPDATE nicely |
| `/products`, `/products/:id` | owner/manager | catalog table (server-side paging/filter), variants, stock across stores |
| `/inventory` | all | stock per store, batches, movements ledger, adjustments |
| `/orders`, `/orders/:id` | all | history, returns, invoice |
| `/purchase-orders`, `/purchase-orders/:id` | owner/manager | create, send, receive (with batch/expiry entry) |
| `/transfers` | owner/manager | request / approve / dispatch / receive |
| `/alerts` | owner/manager | list, resolve |
| `/reports` | owner/manager | valuation, sales, slow movers, CSV export |
| `/settings` | owner | org, stores, users, invites |

Store switcher in the header (assigned stores only). Selected store lives in the URL (`?store=`).

---

## 11. Week-by-Week Plan

### Week 1: Foundation ✅
- [x] Spring Boot 4.2 / Java 25 / Maven wrapper; Postgres + Flyway (`ddl-auto=validate`, `open-in-view=false`)
- [x] `docker-compose.yml`: Postgres 18, Redis 8, Mailpit
- [x] Problem Details error handler + `ApiException` + `code`/`requestId`; `RequestIdFilter` + MDC logging
- [x] Actuator health probes, springdoc (`/api/docs`), `GET /api/v1/meta`
- [x] Tests: `@WebMvcTest` for errors, `@SpringBootTest` + Testcontainers Postgres
- [x] React 19 + Vite + TS (strict) + Tailwind 4 + Router + TanStack Query + axios; Vite proxy to the API
- [x] GitHub Actions CI (backend `mvnw verify`, frontend lint + build)
- **Done when:** `docker compose up` + API + `pnpm dev` show "Connected" on the home page; tests green.

### Week 2: Auth, Multi-Tenancy, RBAC ✅
- [x] Flyway V2: organizations, stores, users, user_stores, refresh_tokens, password_reset_tokens, invites, invite_stores
- [x] `@TenantId` on tenant entities + `CurrentTenantIdentifierResolver` from the JWT (root mode for login/refresh/invites); tests prove org A can't read org B
- [x] Spring Security: stateless chain, bcrypt, JWT (access 15m, in memory on the client) + refresh (7d, httpOnly cookie, rotated, reuse detection, 10s race grace)
- [x] Register (org + owner + first store), login, refresh, logout, me, invites (email via Mailpit), forgot/reset password
- [x] `@PreAuthorize` + `StoreAccessService`; login/forgot rate limits (Redis fixed window, in-memory fallback)
- [x] Spring Data auditing (`created_by`/`updated_by`), Hibernate timestamps
- [x] Web: shadcn/ui, auth pages, Zustand session, axios refresh interceptor (single flight), protected + role routes, store switcher, settings (stores, team + invites, organization); API types from openapi-typescript
- **Done when:** register → invite a cashier → cashier logs in and sees only their store. ✅ (checked in the browser)

### Week 3: Catalog & Inventory Core ✅
- [x] Categories (one level of nesting), suppliers, products, variants (MapStruct DTOs, unique SKU/barcode → `DUPLICATE_SKU`/`DUPLICATE_BARCODE`, price ≤ MRP)
- [x] Optimistic locking on products/variants: PATCH carries `version`, stale → 409 `CONCURRENT_UPDATE`
- [x] stock_levels, batches, append-only stock_movements (DB trigger); adjustments + opening stock; FEFO removals; `INSUFFICIENT_STOCK`
- [x] Search/filter with JPA **Specifications** + whitelisted sorting; inventory list as HQL projections; barcode/SKU lookup with availability
- [x] Query-count assertion on the product list (3 statements whatever the page size)
- [x] Envers on products + variants (who/when in `revinfo`), field-level diff history endpoint. Stock history = the ledger.
- [x] Seed profile: demo org, 3 stores, staff, 900 products / ~2k variants, batches with expiries (some expired, ~7% low)
- [x] Web: products list/detail/new (variants editor, stock by store, history), inventory with low/expiring views, item page with batches + add/remove stock, ledger, suppliers & categories, dashboard tiles
- **Done when:** a manager can build a catalog, enter opening stock and see the ledger. ✅ (checked in the browser)

### Week 4: POS & Concurrency (the centrepiece) ✅
- [x] Sales orders + lines + GST on tax-inclusive prices (CGST/SGST vs IGST by place of supply), line discounts, bill rounded to the rupee
- [x] Reserve → pay → commit with FEFO allocation (expired batches never sold); cancel/return puts stock back in the right batch
- [x] Optimistic (+ retry), pessimistic and conditional-update reservations behind one interface; benchmarked (`docs/PERFORMANCE.md`), conditional is the default
- [x] Idempotency-Key on checkout (replay / 422 on a different body); reservation expiry job (held bills, 15 min)
- [x] **Concurrency integration tests** (100 threads for the last 10 units per strategy, opposite-order multi-line bills, holds vs sales, over HTTP)
- [x] Invoice PDF (OpenPDF), gapless invoice numbers per store and financial year
- [x] Web: POS screen (scan/search, keyboard shortcuts, persisted cart, split payment, change, hold, invoice print), orders list/detail, returns, cancel, take payment
- **Done when:** concurrency tests prove zero oversell; a full counter sale prints an invoice. ✅ (checked in the browser)

### Week 5: Purchasing & Transfers ✅
- [x] POs with state machine (draft → sent → part/fully received, cancel or close short), PDF emailed to the supplier, partial goods receipts (several batches per line) → batches + PURCHASE_RECEIPT movements; draft edits guarded by version
- [x] Transfers state machine (requested → approved → in transit → received, reject/cancel) with FEFO dispatch (TRANSFER_OUT), receive into the same batch numbers/expiries (TRANSFER_IN) and per-line shortfall
- [x] Activity timeline per document (sales orders, POs, transfers) in an append-only `document_activity` table instead of Envers on documents (Envers stays on the catalog): see PROGRESS.md
- [x] Web: PO list/create/detail with receive dialog (batch + expiry entry, split batches), transfer board by status, new transfer, transfer detail with dispatch/receive counts; timelines on orders too
- **Done when:** stock flows supplier → warehouse → outlet → customer with a full audit trail. ✅ (checked in the browser: PO → MG Road, transfer → Koramangala with 1 short, sale took the transferred batch)

### Week 6: Events & Batch Jobs ✅
- [x] Kafka in docker-compose (KRaft, single node); outbox table + publisher (`SKIP LOCKED`, async batch send); idempotent consumers (`processed_events`)
- [x] Alerts (low stock from `stock.changed`, near expiry, expired, ledger mismatch), deduped by a partial unique index, auto-resolved; email notifications (per low-stock alert, one expiry digest per store)
- [x] Spring Batch: CSV product import (chunk 500, skip + error report, restartable), expiry scan, reorder → draft POs, ledger reconcile; ShedLock + one run per date
- [x] Tests: Testcontainers Kafka; job tests through the API (Batch 6 runs asynchronously; tests poll the job repository)
- [x] Web: alerts page + header badge (polling), owners can run nightly jobs now, CSV import with progress + error report download
- **Done when:** selling below the reorder level raises an alert and the nightly job drafts the PO. ✅ (checked in the browser + Mailpit: sale → LOW_STOCK alert + emails → reorder job drafted the PO)

### Week 7: Reports, Performance, Observability ✅
- [x] Reports as SQL → DTO projections with window functions: dashboard KPIs, sales trend (7-day moving average), best sellers (rank, share, ABC), slow movers / dead stock (days of cover), stock value by category, store comparison (owners); seed now simulates 60 days of sales
- [x] Redis report cache with `X-Cache: HIT|MISS|STALE`: batched generation eviction from `stock.changed`, stale-while-revalidate, bulkhead (3 concurrent reports)
- [x] Partial index from `EXPLAIN ANALYZE` on 370k orders (V7); k6 load test (checkout + stock list + dashboard) on a restored snapshot per run; pool size measured → `docs/PERFORMANCE.md`
- [x] Micrometer metrics (sales/min, sale value, retries, API errors by code, outbox pending/lag, report cache, report compute time) → Prometheus + provisioned Grafana dashboard (`--profile observability`)
- [x] Web: dashboard sales chart + KPIs + best sellers (Recharts, lazy-loaded), reports page with CSV export, dark mode (light/dark/system), header nav on one row
- **Done when:** real numbers exist for the resume bullets. ✅ (see PERFORMANCE.md)

### Week 8: Testing, Deploy, Docs
- [x] JaCoCo report in CI (94% lines), RBAC matrix test over every endpoint × role, Playwright E2E (register → catalog → PO receive → POS sale → report) as a CI job
- [x] Multi-stage Dockerfile (layered jar, JRE, non-root, container-aware heap); virtual threads on
- [x] Deploy config: `render.yaml` (API, `EVENTS_MODE=inline`), `frontend/vercel.json` (rewrite /api → Render), keep-alive workflow, `docs/DEPLOY.md`
- [x] Deployed: Neon (Singapore), Render API + Key Value, Vercel web (https://stockpilot-ten-pi.vercel.app); demo data seeded
- [x] README: screenshots, architecture diagram, decisions, demo logins, "how overselling is prevented"
- **Done when:** live demo link works and CI is green.

---

## 12. Key Engineering Decisions (README, interview gold)

1. **Optimistic vs pessimistic locking**: measured, not guessed (benchmark in PERFORMANCE.md).
2. **Ledger + cached balance**: auditability of an append-only log, speed of a single row read.
3. **`@TenantId`** over schema-per-tenant: simpler ops at this scale, isolation enforced by Hibernate.
4. **Transactional outbox** over sending to Kafka inside the transaction: no dual-write bug.
5. **`open-in-view=false` + query-count tests**: N+1 is caught in CI, not in production.
6. **Flyway + `validate`**: the schema is code-reviewed SQL, never auto-generated.
7. **Idempotency keys** at checkout: safe retries on flaky shop Wi-Fi.
8. **Modular monolith**: module boundaries without microservice overhead (Spring Modulith check is an optional extra).
9. **Problem Details (RFC 9457)** with stable error codes: the UI switches on `code`, not on message text.

---

## 13. Resume Bullets (fill in real numbers after Weeks 7–8)

- Built **StockPilot**, a multi-tenant inventory & POS platform for multi-store retailers (Java 25, Spring Boot, Hibernate, PostgreSQL, Kafka, React/TypeScript), deployed with CI/CD.
- Guaranteed **zero overselling under concurrent checkouts** with a conditional-update reservation, FEFO batch allocation and idempotent checkout; verified with 100-thread Testcontainers tests and benchmarked against optimistic and pessimistic locking (optimistic failed 68% of hot-item checkouts; conditional 483 vs 401 req/s).
- Built reliable event-driven alerts with a **transactional outbox + Kafka** and nightly **Spring Batch** jobs (expiry scan, auto-reorder, CSV import of __k products in __ s).
- Cut report queries from 40–92 ms to 1–8 ms on 370k orders with a partial index found via EXPLAIN ANALYZE, and dashboard p95 under load from 1.04 s to 58 ms (checkout p95 625 → 83 ms at 150 checkouts/s) with a Redis cache using stale-while-revalidate and a bulkhead; kept N+1 queries out with query-count assertions in CI.
- Added a full audit trail with **Hibernate Envers** and an append-only stock ledger reconciled nightly.

---

## 14. Scope Control

**Must have:** Weeks 1–5 + outbox/alerts + deploy + README.
**Nice to have:** Spring Batch import, Grafana, Playwright, dark mode, Spring Modulith verification.
**Out of scope:** payment gateway, e-commerce storefront, accounting/Tally sync, mobile app, offline POS.
If behind schedule: drop Kafka for in-process `@TransactionalEventListener` + outbox table (keep the pattern, skip the broker).
