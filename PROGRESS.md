# StockPilot: Progress Log

Read `PLAN.md` for the full plan. Update this file at the end of every session.

## Current status

- **Phase:** Week 4 ✅ (POS + concurrency), done 2026-12-20. Weeks 1–3 ✅ 2026-12-20.
- **Next step:** Week 5, purchasing & transfers (PLAN.md §11). Reuse `document_counters` for PO/transfer numbers and `InventoryService.post` for receipts/transfers.
- **Tests:** 80 backend (JUnit + Testcontainers Postgres/Redis), frontend typecheck/lint/build. Opt-in benchmark: `./mvnw test -Dtest=ReservationBenchmark -Dsurefire.excludedGroups= -Dgroups=benchmark`. Browser checks: Week 2 auth flow; Week 3 inventory/catalog; Week 4 POS scan/search → charge (change) → invoice PDF → order detail → partial return.
- **CI:** Week 1's frontend job failed (pnpm version not found); fixed in `6529c9b`, so check the next push's run.

## How to run

```bash
orb start                                   # Docker runtime on this machine (OrbStack)
export JAVA_HOME=/opt/homebrew/opt/openjdk@25
export DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock      # for Testcontainers
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock

docker compose up -d --wait                 # postgres :5432, redis :6379, mailpit http://localhost:8025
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

