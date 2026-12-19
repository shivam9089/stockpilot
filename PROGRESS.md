# StockPilot: Progress Log

Read `PLAN.md` for the full plan. Update this file at the end of every session.

## Current status

- **Phase:** Week 1 ✅ (foundation), done 2026-12-20. Not committed yet.
- **Next step:** Week 2, auth + multi-tenancy (`@TenantId`) + RBAC (see PLAN.md §11).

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
cd frontend && pnpm lint && pnpm build
```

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
