# StockPilot: Progress Log

Read `PLAN.md` for the full plan. Update this file at the end of every session.

## Current status

- **Phase:** Week 6 ✅ (events + batch jobs), done 2026-12-20. Weeks 1–5 ✅ 2026-12-20. Branches (stacked, none merged to `main` yet): `week-4-pos` → `week-5-purchasing` → `week-6-events`.
- **Next step:** Week 7, reports, performance, observability (PLAN.md §11). Ideas noted while building: tidy the header nav (it wraps to two rows), datasource-proxy query counts on list endpoints, Prometheus metrics for outbox lag and job runs.
- **Tests:** 96 backend (~35 s; needs Docker: Postgres, Redis, Kafka containers) (JUnit + Testcontainers Postgres/Redis), frontend typecheck/lint/build. Opt-in benchmark: `./mvnw test -Dtest=ReservationBenchmark -Dsurefire.excludedGroups= -Dgroups=benchmark`. Browser checks: Week 2 auth flow; Week 3 inventory/catalog; Week 4 POS scan/search → charge (change) → invoice PDF → order detail → partial return; Week 5 PO create → send → receive (batch/expiry) → transfer request → approve → dispatch → receive with shortfall → sale takes the transferred batch; Week 6 POS sale below reorder level → alert + badge + emails (Mailpit) → reorder job drafted the PO; CSV import page with skipped rows.
- **CI:** Week 1's frontend job failed (pnpm version not found); fixed in `6529c9b`, so check the next push's run.

## How to run

```bash
orb start                                   # Docker runtime on this machine (OrbStack)
export JAVA_HOME=/opt/homebrew/opt/openjdk@25
export DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock      # for Testcontainers
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock

docker compose up -d --wait                 # postgres :5432, redis :6379, kafka :9092, mailpit http://localhost:8025
cd backend && ./mvnw spring-boot:run        # API :8080  (docs http://localhost:8080/api/docs)
cd backend && ./mvnw verify                 # tests (needs Docker for Testcontainers)
cd frontend && pnpm install && pnpm dev     # web :5173 (proxies /api and /actuator to :8080)
cd frontend && pnpm lint && pnpm typecheck && pnpm build
cd frontend && pnpm gen:api                 # regenerate src/lib/api-types.ts (API must be running)

# Demo data (about 20 s): 3 stores, staff, 900 products / ~2k variants, batches, ledger
cd backend && ./mvnw -q package -DskipTests && java -jar target/backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=seed [--app.seed.reset=true]
```

**Local test logins** (local DB only, created during the Week 2 browser check; password `Passw0rd!`, same as the test fixture): `owner@demo.test` (owner, "Sharma Medicals"), `cashier@demo.test` (cashier, MG Road only). Emails land in Mailpit: http://localhost:8025

**Demo logins** (from the seed, local only; password `Demo@12345`, set by `SEED_PASSWORD`): `owner@stockpilot.demo` (all stores), `manager@stockpilot.demo` (MG Road + Koramangala), `cashier@stockpilot.demo` (MG Road).

## Decisions / gotchas

- **Versions (Dec 2026):** Java 25 (Homebrew `openjdk@25`, keg-only: not on PATH, set `JAVA_HOME`), Spring Boot 4.2.1 / Spring 7 / Hibernate 7, Postgres 18, React 19, Vite 8, TypeScript 7, Tailwind 4, pnpm 12.
- **Spring Boot 4 test modules are split:** `TestRestTemplate` needs the legacy `spring-boot-restclient` module, so integration tests use **`RestTestClient`** + `@AutoConfigureRestTestClient` (from `spring-boot-resttestclient`). `@WebMvcTest` lives in `org.springframework.boot.webmvc.test.autoconfigure`.
- **Testcontainers + OrbStack:** there is no `/var/run/docker.sock` on the Mac, so tests fail with "Could not find a valid Docker environment" unless `DOCKER_HOST` points at `~/.orbstack/run/docker.sock` (exports above). CI on GitHub's runners needs nothing.
- **Postgres 18 image:** volume is mounted at `/var/lib/postgresql` (not `/data`); 18+ images keep data in a versioned subfolder.
- Schema is owned by **Flyway** (`db/migration/V<n>__name.sql`); Hibernate runs with `ddl-auto=validate`. Never edit an applied migration: add a new one.
- `spring.jpa.open-in-view=false`: load everything a response needs inside the service transaction.
- **Errors:** throw `ApiException(status, code, message)` from services; `GlobalExceptionHandler` turns everything (including framework 404/405/bad JSON) into Problem Details with `code` + `requestId`. Validation → `VALIDATION_FAILED` + `fields`. Unknown exceptions → 500 `INTERNAL_ERROR` with no internals leaked.
- `RequestIdFilter` reuses a safe incoming `X-Request-Id` (≤64 chars of `[A-Za-z0-9._-]`), otherwise generates a UUID; it's in the MDC (log pattern shows it) and echoed in the response header.
- Frontend: `@/` alias → `src/`; axios base `/api/v1` (`VITE_API_URL` overrides for deploy); `toProblem(err)` normalises errors. Lint is **oxlint** (Vite's template default).

### Week 2: auth & tenancy
- **Tenancy = Hibernate `@TenantId`** on `TenantEntity` (`org_id`). `TenantFilter` (after the JWT filter) puts the token's org into `TenantContext`; `TenantIdentifierResolver` hands it to Hibernate. **The tenant is fixed when a session opens**, so set it *before* the transaction starts (`TenantTx.as(org, ...)` / `TenantTx.root(...)`).
- `TenantContext.NONE` (0) = not signed in → tenant queries return nothing. `ROOT` (-1) = no filter, used only in `TenantTx.root` for login, refresh, register, password reset and invite preview/accept. In root, Hibernate keeps an explicitly assigned `org_id` on insert (`AppUser(orgId, …)`, `Store.firstStoreOf`).
- ⚠️ **Native SQL is not tenant-filtered** (used on purpose in `UserRepository.emailExistsAnywhere`). Any other native query must add `org_id = ?` itself. In root transactions filter by org explicitly too (`findAllByOrgIdOrderByNameAsc`).
- Non-tenant tables: `organizations`, `refresh_tokens`, `password_reset_tokens` (looked up by token hash only).
- **Emails are unique platform-wide** (`citext`): one login = one org. Login doesn't need an org picker (DeskFlow did).
- **Tokens:** access JWT HS256 (`sub`=userId, `org`, `role`), 15 min, kept only in memory on the client. Refresh, invite and reset tokens are 256-bit random values; only SHA-256 is stored. Refresh cookie `sp_refresh`: httpOnly, SameSite=Lax, `Path=/api/v1/auth`, `Secure` via `COOKIE_SECURE`.
- **Refresh rotation:** row lock (`findForUpdate`) serialises concurrent refreshes. A rotated token used again within `app.jwt.refresh-grace` (10s) → 409 `REFRESH_RACE` (client retries once); later → whole family revoked (reuse = theft). Failures are *returned* from the transaction and thrown afterwards, so the revocation commits. Tests set the grace to 0s.
- Auth endpoints except `/auth/me` ignore the `Authorization` header (custom `BearerTokenResolver`), so an expired token sent with `/auth/refresh` can't 401 it.
- Role change / deactivation / password reset revoke the user's refresh tokens; the access token lives ≤15 min. Owners can't change their own role or deactivate themselves (`CANNOT_CHANGE_SELF`).
- `StoreAccessService.require(storeId)`: owners → any store in their org; others → `user_stores` only (403 `STORE_ACCESS_DENIED`). Other orgs' ids → 404 via the tenant filter.
- Security errors from the filter chain (401/403) are written by `SecurityProblemHandlers` in the same Problem Details shape; `@PreAuthorize` denials go through `GlobalExceptionHandler` (`AccessDeniedException` → 403 `FORBIDDEN`). `DataIntegrityViolationException` → 409 `CONFLICT`.
- Login always runs bcrypt (dummy hash for unknown emails) → no timing leak; forgot-password always returns 202.
- **Rate limits:** `RateLimiter` = Redis Lua `INCR`+`PEXPIRE`, falls back to memory if Redis is down. Login 5/min/IP + 10/min/account, forgot 5/min/IP, 429 + `Retry-After`. IP = `getRemoteAddr()` for now: set `server.forward-headers-strategy` and trust the proxy chain at deploy time (Week 8).
- **Mail:** `MailAfterCommit` sends after the transaction commits, synchronously, and logs failures. Becomes the outbox in Week 6. Tests swap `Mailer` for `CapturingMailer`. Links put tokens in the URL **fragment** (`#token=`) so they never reach server logs.
- **Tests:** `support/IntegrationTest` base = one shared Spring context (Postgres + Redis Testcontainers, `RestTestClient`, raised rate limits). Tests isolate by unique emails/orgs, no table cleanup. `@WebMvcTest` slices now get Boot's default security → `@WithMockUser` + `csrf()`.
- **OpenAPI → TS:** `OpenApiConfig` marks all fields of non-`*Request` schemas as required (records always serialise every field), so generated types aren't all optional. Nullable response fields (gstin, address, lastLoginAt) are still typed as non-null: handle with `??`. `default-produces-media-type: application/json`.
- **Frontend:** **TypeScript pinned to 6.x**: TS 7 (the native compiler) has no JS compiler API, which openapi-typescript needs. shadcn (style `base-nova`, Base UI primitives, not Radix). Its init added a third-party `cn` package; replaced with the standard `clsx` + `tailwind-merge` in `src/lib/utils.ts`. Generated `src/components/ui/**` and `src/lib/api-types.ts` are excluded from oxlint.
- Frontend auth: `refreshSession()` single-flight on app start and on any 401 (one retry per request). Store selection lives in `?store=` (+ localStorage fallback). Role checks in the UI are cosmetic; the API enforces them.
- Main JS chunk is ~200 kB gzip (React, Router, Zod, axios, RHF): fine for now, revisit in Week 7. Less-visited pages are route-level `lazy`.
- Browser-check note: on 2026-12-20 the Chrome extension's mouse clicks stopped reaching the page partway through (even plain links). Script-driven `element.click()` worked, so this was the tool, not the app.

### Week 3: catalog & inventory
- **Jackson 3 (Boot 4) rejects a missing JSON field mapped to a primitive** (`FAIL_ON_NULL_FOR_PRIMITIVES` is on by default): use wrapper types (`Boolean`, `Integer`) for optional request fields.
- ⚠️ **citext + bound parameters:** `citext_col = :param` is resolved as text = text, i.e. **case-sensitive**, because Hibernate binds varchar. Compare `lower(col) = lower(:p)` (see `ProductVariantRepository`). The DB unique constraints on citext are still case-insensitive.
- **Nullable in the API contract:** put `com.stockpilot.common.web.Nullable` on response DTO fields that can be null. `OpenApiConfig` turns it into `T | null` (refs → `oneOf [$ref, null]`), so the generated TS forces null handling. Regenerate with `pnpm gen:api`.
- **Ledger:** every stock change goes through `InventoryService.post` (MANDATORY transaction): `ensureRow` (native `INSERT … ON CONFLICT DO NOTHING`, **org_id passed explicitly**) → `SELECT … FOR UPDATE` on the stock_levels row → batch → update `on_hand` + append a movement with `balance_after`. Lines sorted by variant id (no deadlocks); a variant once per posting (`DUPLICATE_LINE`). Removals without a batch go FEFO (`expiry asc nulls last, id`). `stock_movements` is `@Immutable` + DB trigger forbids UPDATE (DELETE allowed so org deletion can cascade).
- Invariant tested: `on_hand = Σ batches = Σ movements` per (store, variant). Untracked products use batch `-`. Opening stock may include already-expired batches (the demo uses that).
- Adjustment reasons: OPENING_STOCK = add only (type OPENING); DAMAGE/THEFT/EXPIRED = remove only; COUNT_CORRECTION/OTHER either way (type ADJUSTMENT).
- **Low stock = stocked here** (has a stock_levels row) **and** reorderLevel > 0 **and** on_hand ≤ reorderLevel. Items never carried by a store show "Not stocked" (`StockRow.stocked = false`), not "low".
- Inventory reads are HQL projections built with `inventory/Hql` (only present filters become SQL: no `(:p is null or …)`). Stock list = every active variant **left-joined** to that store's stock row (ad-hoc entity join). "Today" for expiry = org timezone (`StockQueryService.today()`), returned in the summary so the UI doesn't use the browser clock.
- **Product list = 3 statements** (page with category entity graph, count, variants `IN (page ids)`); `CatalogTests.productListRunsAFixedNumberOfQueries` asserts it via Hibernate statistics (enabled in test properties only). Spring Data skips the count on a short first page.
- **Envers:** products + variants audited; superclass fields (org, created_by…) aren't. Relations to Category/Supplier are `NOT_AUDITED` targets. `revinfo` stores user_id + org_id (`AuditRevisionListener`). Tables are created by Flyway with exact names (`*_aud`, `rev`, `revtype`); settings under `spring.jpa.properties.hibernate.envers`. Audit tables aren't tenant-filtered: `ProductHistoryService` checks the product exists in the tenant first. Version-only revisions are dropped from the diff.
- **MapStruct** with `unmappedTargetPolicy=ERROR` and the spring component model (compiler args in the pom).
- `PageResponse<T>` (`items, page, size, totalElements, totalPages`) instead of serialising Spring's `PageImpl`; `Paging.of` whitelists sort keys.
- **Seeder** (`seed/DemoSeeder`, profile `seed`): goes through the real services with a fake owner `SecurityContext` + `TenantContext`; deterministic `Random(42)`; reset deletes the old demo org (audit rows first: they have no FK to the org). Runs with `server.port: 0`, because turning off the web stack removes `HttpSecurity`, which the security config needs.
- Frontend: lists keep filters in the URL (`useSearchState`), `keepPreviousData` while paging, debounced search. Use `useWatch` rather than `form.watch()` (React Compiler lint). API calendar dates are parsed as local dates (`parseDay`), never `new Date('YYYY-MM-DD')` (UTC shift).
- The browser tool's mouse clicks worked normally this time, so the Week 2 note about them was a tool problem.

### Week 4: sales & POS
- **Flow:** DRAFT → RESERVED → PAID → PARTIALLY_RETURNED/RETURNED; CANCELLED from DRAFT/RESERVED (anyone) or PAID (manager, nothing returned). Transitions only via `SalesOrder.moveTo` (409 `INVALID_STATE_TRANSITION`). `POST /stores/{id}/checkout` = create + reserve + pay in one transaction; `POST /stores/{id}/orders` with `hold=true` reserves for `app.sales.reservation-ttl` (15m); `ReservationExpiryJob` (every 60s, plain JDBC scan, then one tenant transaction per order) cancels stale holds.
- **Reservation** = `stock_levels.reserved` only (no batches, no ledger). Payment posts SALE via `InventoryService.post(..., Options.sale(today))`: consumes the reservation and takes FEFO batches, **skipping expired ones**. Sellable = on_hand − reserved − units in expired batches. Allocations (`sales_line_allocations`) record which batches a line used; returns go back latest-expiry first.
- **Strategies:** `ReservationMode` OPTIMISTIC / PESSIMISTIC / CONDITIONAL (`app.sales.reservation-mode`, default CONDITIONAL, see `docs/PERFORMANCE.md`: optimistic lost 68% of hot-item checkouts). The conditional path is a native UPDATE, so don't load the `StockLevel` entity before it in the same transaction (it would be stale).
- **Why `SalesService` uses `TransactionTemplate`, not `@Transactional`:** `ConcurrencyRetry` must re-run the whole transaction (optimistic loss / deadlock), and an idempotency unique-index violation kills the transaction, so the replay lookup needs a fresh one.
- **Idempotency:** header `Idempotency-Key` (8–64 `[A-Za-z0-9_-]`), unique per store; `request_hash` = SHA-256 of a canonical request string (`RequestHash`). The order row is inserted and flushed first, so a concurrent duplicate blocks on the index, then replays. Response header `Idempotent-Replayed`. The web cart keeps one key until the bill changes.
- **Lock order** everywhere: order row (`orders.lock`) → stock rows by variant id → invoice counter. Invoice numbers `STORECODE/2627/00001` are gapless per store + financial year (`document_counters`, `INSERT … ON CONFLICT DO UPDATE … RETURNING`), taken last because they serialise payments per store.
- **GST (`Gst`)**: prices are tax-inclusive; tax carved out per line; intra-state = two equal rounded halves (taxable = total − 2·half), IGST if the customer GSTIN's state ≠ store state (store GSTIN, else org GSTIN). Bill rounds to the rupee (HALF_UP). Refunds pro rata, the last one takes the remainder. Money is always scale 2 (`Gst.ZERO`, `Gst.money`), otherwise JSON shows `200` vs `200.00`.
- Returns: same day (org timezone) for anyone, later → `MANAGER_REQUIRED`. Errors carry extra fields via `ApiException.with(...)` (e.g. `OUT_OF_STOCK` has `variantId`, `available`).
- **Invoice PDF:** OpenPDF 4 (package `org.openpdf.text`), Helvetica (no ₹ glyph → "Rs."). The web fetches it as a blob (needs the auth header) and opens it in a new tab.
- `management.health.mail.enabled=false`: SMTP being down made `/actuator/health` 503 (and failed `healthIsUp` whenever Mailpit wasn't running, including CI).
- Scheduling: `SchedulingConfig` (`app.scheduling.enabled`, off in the seed profile). ShedLock comes in Week 6.
- `Hql` moved to `common/persistence` (public) for use outside inventory.

### Week 5: purchasing & transfers
- **POs** (`purchasing/`): DRAFT → SENT → PARTIALLY_RECEIVED → RECEIVED; DRAFT/SENT → CANCELLED; PARTIALLY_RECEIVED → CLOSED (short). Numbers `PO/<store>/2627/0001` from `DocumentNumbers` (the old `InvoiceNumbers`, now one class for INVOICE/PURCHASE_ORDER/TRANSFER). Drafts are replaced whole by `PUT` with `version` (stale → `CONCURRENT_UPDATE`); old lines are deleted and flushed before inserting new ones because Hibernate inserts before it deletes (unique po + variant).
- **Receipts:** lines = (PO line, qty, batchNo, expiry, unitCost); a PO line may appear several times (several lots). Tracked items need batch + expiry (`BATCH_REQUIRED`), past expiry → `EXPIRED_ON_ARRIVAL`, over-receipt → `RECEIPT_EXCEEDS_ORDERED`. Batch cost = receipt cost (defaults to the PO line cost), not the catalog cost.
- **`InventoryService.post` duplicate rule changed:** a variant may repeat when each line is a different batch (by batchId, or by batchNo for new incoming lots); two FEFO removals of one variant are still `DUPLICATE_LINE`. Movements come back in variant-id order (stable sort), which receipts and transfers rely on to pair movements with their lines.
- **Send** emails the PO PDF via `MailAfterCommit` (attachments now supported by `Mailer`; `CapturingMailer` records them). Supplier without email → just marked sent.
- **Transfers** (`transfer/`): REQUESTED → APPROVED → IN_TRANSIT → RECEIVED; REQUESTED → REJECTED; REQUESTED/APPROVED → CANCELLED. Request: manager of either store; approve/reject/dispatch: source store; receive: destination; owners anything. `TransferDetail.actions` tells the UI what the current user may do. Dispatch = TRANSFER_OUT with `Options(false, today)` (FEFO, no expired batches); `stock_transfer_batches` keeps batch no/expiry/cost; receive = TRANSFER_IN into the same batch numbers, filling batches in FEFO order; shortfall = sent − received (no extra movement: the units already left the source).
- `GET /stores/directory` (owners + managers): every active store's id/code/name/type, so a manager can pick the other side of a transfer. Managers can't read another store's stock, so the new-transfer page searches the catalog through their own store.
- **Activity timeline instead of Envers for documents:** `document_activity` (append-only via the ledger trigger), written in the same transaction by `ActivityLog.record`; `ActivityLog.timeline` flushes first, and detail builders call it **before** reading `getVersion()` so the returned version is current. Sales orders record SOLD/CREATED/HELD/PAID/CANCELLED/RETURNED/EXPIRED (expiry by "system", no user). Envers remains on products/variants for field-level diffs.
- Shared PDF helpers in `common/pdf/PdfKit` (`twoLine` fixes the invoice item cell alignment). OpenAPI schema names are global: avoid two DTOs with the same simple name (`ReasonRequest` is in `common/web`; the transfer store DTO is `TransferStore`, the PO supplier DTO `PoSupplier`). `ActivityLog.Entry` shows up as schema `Entry`.
- Test helpers `stock`, `onHand`, `batchQty`, `assertLedgerBalanced` and `jdbc` now live in `IntegrationTest`.

### Week 6: events, alerts, batch jobs
- **Outbox:** `Outbox.emit` (MANDATORY tx) inserts into `outbox_events` (envelope JSON: eventId, type, orgId, occurredAt, data). `InventoryService.post` emits one `stock.changed` per (store, variant) touched. `OutboxPublisher` (every `app.events.publish-interval`, 1 s; 100 ms in tests) locks ≤200 rows `FOR UPDATE SKIP LOCKED`, sends them all asynchronously, then marks published in order up to the first failed ack. At-least-once; idempotent producer keeps per-partition order. Sending one-by-one with `.get()` was too slow: the seeder's thousands of events delayed later tests by >20 s.
- **Topics** = event types (`stock.changed`, `alert.raised`, `expiry.digest`), 3 partitions, key = aggregate (storeId:variantId, alert id, store id). One `@KafkaListener` (group `stockpilot`, concurrency 3) → `EventDispatcher` → `EventHandler` beans. Per handler, one transaction as the event's tenant: `insert into processed_events … on conflict do nothing`, run the handler only if the row is new. Handlers re-read current state instead of trusting event data. `DefaultErrorHandler`: exponential back-off ~1 min, then log (no DLT yet).
- Handlers have no signed-in user: don't call `CurrentUser.get()` in them (use `orNull`). Plain JDBC there must filter `org_id` explicitly.
- **Alerts:** table `alerts`, no JPA entity (written by handlers/jobs with SQL). Partial unique index `(store_id, type, variant_id, coalesce(batch_id,0)) WHERE status='OPEN'` → `raise` is `INSERT … ON CONFLICT … DO NOTHING RETURNING id`; only a new alert emits `alert.raised`. LOW_STOCK auto-resolves when stock is back above the level; expiry alerts close when the batch is empty. `AlertNotifier` mails owners + the store's managers (LOW_STOCK, LEDGER_MISMATCH; expiry = one digest per store per scan).
- **MailAfterCommit is still used for auth/invite mails and the PO email** (not moved to the outbox): tests read those synchronously, and they work fine after commit. Alert mails go through the outbox. Moving the rest is optional.
- **Spring Batch 6** (Boot 4 `spring-boot-starter-batch-jdbc`): packages moved (`org.springframework.batch.core.job.Job`, `…core.step.Step`, `…batch.infrastructure.item.*`); `JobOperator` replaces `JobLauncher`. Schema from `schema-postgresql.sql` copied into V6 (`spring.batch.jdbc.initialize-schema=never`, `spring.batch.job.enabled=false`). A `@BatchTaskExecutor` virtual-thread executor makes launches asynchronous; `spring.task.execution.mode=force` keeps Boot's own task executor alive despite that bean.
- Nightly jobs are one tasklet step each, looping orgs, with a `ResourcelessTransactionManager` step: each org's work opens its own `TenantTx.as(org)` transaction (a step transaction would already be open as tenant NONE). Exit descriptions carry the summary ("3 draft purchase orders, 12 lines"). Triggers in `NightlyJobs` (crons in `app.jobs.*`, zone Asia/Kolkata, `-` disables; tests disable them) with `@SchedulerLock`; `runDate` is an identifying parameter, so Batch itself refuses a second run for the same date. Owners can run a job now for their org (`POST /jobs/{expiry-scan|reorder|ledger-reconcile}/run`, a unique runId parameter).
- **Reorder:** on_hand + open-PO outstanding ≤ reorder_level, reorder_qty > 0, product has an active preferred supplier → one draft PO per (store, supplier) via `PurchasingService.createAuto` (no access check, `autoGenerated=true`). Re-running orders nothing new. Items without a preferred supplier are skipped.
- **CSV import:** `POST /imports/products` (multipart) saves the file under `app.imports.dir` and starts `productImportJob`. Chunk 500, `FlatFileItemReader` (step-scoped, header checked, line numbers kept), `ImportFormat.validate` (same rules as the API), `ImportWriter` (product by name + brand, categories created, duplicate SKU/barcode → row error), fault-tolerant skip of `ImportRowException`/`FlatFileParseException`, `ImportErrors` writes `import_errors` using the step on the current thread. `ImportJobListener` sets tenant + SecurityContext on the job thread and deletes the file after success; a failed run keeps it, and `POST …/{id}/restart` resumes. Failure exceptions aren't persisted: `JobRunner` shows the last "Caused by" message from the exit description.
- Job/import runs are scoped by the `orgId` job parameter; other orgs get 404.
- Testcontainers: `KafkaContainer("apache/kafka:4.4.0")` with `@ServiceConnection`; one shared context for all integration tests. Async assertions use Awaitility.
- Local data: the reorder job created 24 draft POs (427 lines) for the demo org, since the seed leaves ~7% of items low.

