# StockPilot: Progress Log

Read `PLAN.md` for the full plan. Update this file at the end of every session.

## Current status

- **Phase:** Week 2 ✅ (auth, tenancy, RBAC), done 2026-12-20. Week 1 ✅ 2026-12-20.
- **Next step:** Week 3, catalog + inventory core (see PLAN.md §11).
- **Tests:** 36 backend (JUnit + Testcontainers Postgres/Redis), frontend typecheck/lint/build. Browser check done for register → store → invite → accept → cashier view → sign out.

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
```

**Local test logins** (local DB only, created during the Week 2 browser check; password `Passw0rd!`, same as the test fixture): `owner@demo.test` (owner, "Sharma Medicals"), `cashier@demo.test` (cashier, MG Road only). Emails land in Mailpit: http://localhost:8025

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
