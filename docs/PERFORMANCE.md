# Performance notes

## Reserving stock at checkout: three strategies (Week 4)

A checkout must never sell a unit that isn't there, even when many tills sell the same item at once.
The reservation step is behind one interface (`inventory/ReservationStrategy`) with three
implementations, picked by `app.sales.reservation-mode` (env `RESERVATION_MODE`):

| Strategy | How it stops overselling | What a loser sees |
|---|---|---|
| `OPTIMISTIC` | Read the row, check, write `reserved + q` with `WHERE version = :read` (`@Version`). | Version mismatch → the whole transaction is retried (`ConcurrencyRetry`, 3 attempts, random back-off), then `409 CONCURRENT_UPDATE`. |
| `PESSIMISTIC` | `SELECT … FOR UPDATE` on the stock row, then check and write. | Waits for the row, then sees the up-to-date balance. |
| `CONDITIONAL` | One statement: `UPDATE stock_levels SET reserved = reserved + :q WHERE … AND on_hand - reserved - expired >= :q`. 0 rows = not enough. | Postgres waits on the row lock, re-checks the `WHERE` against the committed row, so it sees the true balance. |

Whatever the strategy, `CHECK (reserved <= on_hand AND on_hand >= 0)` on `stock_levels` is the last line
of defence, rows are locked in variant-id order (no deadlocks on multi-line bills), and payment turns the
reservation into ledger movements through the single posting path (`InventoryService.post`).

### Correctness (in the normal build: `ConcurrencyTests`)

- 100 threads buy the last 10 units → `PESSIMISTIC` and `CONDITIONAL` sell exactly 10 and answer 90 ×
  `OUT_OF_STOCK`. `OPTIMISTIC` never oversells either, but can sell fewer than 10: losers that run out of
  retries get `CONCURRENT_UPDATE` while stock is still there.
- 60 threads with two-line bills in opposite item order (A+B / B+A) → all succeed, no deadlocks.
- Held bills and counter sales racing for 20 units → exactly 20 succeed.
- After every race: `on_hand = Σ batches = Σ ledger`, `reserved` back to 0, invoice numbers 1…n with no gaps.

### Throughput (`ReservationBenchmark`, opt-in)

```bash
cd backend && ./mvnw test -Dtest=ReservationBenchmark -Dsurefire.excludedGroups= -Dgroups=benchmark
```

400 one-unit checkouts from 32 threads straight into `SalesService` (full checkout: order insert,
reservation, FEFO `SALE` movements, payment, invoice number), Postgres 18 in Testcontainers, Hikari pool 10.
Median of 3 rounds after a warm-up. Apple M4 (10 cores), 2026-12-20.

| Scenario | Strategy | Requests/s | Sold | `CONCURRENT_UPDATE` |
|---|---|---:|---:|---:|
| hot item (1 variant) | OPTIMISTIC | 401 | 128 | 272 |
| hot item (1 variant) | PESSIMISTIC | 461 | 400 | 0 |
| hot item (1 variant) | CONDITIONAL | 483 | 400 | 0 |
| spread (40 variants) | OPTIMISTIC | 864 | 400 | 0 |
| spread (40 variants) | PESSIMISTIC | 979 | 400 | 0 |
| spread (40 variants) | CONDITIONAL | 1085 | 400 | 0 |

(Requests/s counts failed requests too; optimistic on the hot item completed only 128 sales.)

### Decision: `CONDITIONAL` is the default

- On a hot item, optimistic locking turned 68% of checkouts into errors even with stock on the shelf.
  Three retries aren't enough when 32 transactions fight over one row; more retries just burn
  connections. Optimistic locking suits rarely-contended rows (product edits use it, Week 3); a best
  seller at a busy counter is the opposite.
- `CONDITIONAL` was fastest in both scenarios: one round trip, no read-then-write window, no retry loop.
  `PESSIMISTIC` is close and equally correct; it needs a read before the write.
- Why the gap is small: after reserving, every strategy holds the stock row lock until commit (payment
  posts `SALE` movements on the same row), and the gapless invoice counter serialises payments per store.
  The strategies differ mostly in how losers behave, which is what decides correctness under load.

Caveats: one machine, the database on the same host, synthetic load. The per-store invoice counter caps
one store's checkout rate (here at several hundred per second, far above any real counter).

## Reports: indexes from `EXPLAIN ANALYZE` (Week 7)

The seed's 60 days of sales (3k orders) are too small to show anything, so `docs/perf/scale-sales.sql`
copies them 120 times into the past: **369k orders, 653k lines, 655k allocations** (one tenant;
the other tenants' rows would only add to what a missing index has to skip). The plans come from
`docs/perf/explain-reports.sql`; the endpoint times are the median of 7 calls after 2 warm-ups with the report
cache off (`--app.reports.cache-enabled=false`), MG Road store, Apple M4, Postgres 18 in OrbStack, 2026-12-21.

What `EXPLAIN (ANALYZE, BUFFERS)` showed before:

- **Trend / dashboard:** a parallel seq scan of all of `sales_orders` (11.6k buffers) to find a store's
  1,171 paid orders of the last 36 days. `ix_sales_orders_store_time` is on `created_at`, not `paid_at`.
- **Store comparison:** the same seq scan inside a nested loop, **once per store** (`loops=3`).
- **Slow movers:** "last sold" was an all-time `max(paid_at)` per item: a hash join over every sales line the
  store ever had (387k rows), whatever the window.

Changes: one partial index, `ix_sales_orders_store_paid (store_id, paid_at) INCLUDE (org_id, grand_total,
refunded_total) WHERE status IN ('PAID','PARTIALLY_RETURNED','RETURNED')` (V7). Its `WHERE` repeats the reports'
status list on purpose: the planner only uses a partial index when the query implies its predicate. "Last sold" now looks back
365 days (or the window, if longer).

| Query (database time) | Before | After |
|---|---:|---:|
| Trend: paid orders + line profit, 36 days | 40.5 ms | 5.1 ms |
| Store comparison, 2 periods, 3 stores | 88.5 ms | 0.8 ms |
| Slow movers: sales per stocked item | 92.2 ms | 7.8 ms (index + 1-year lookback) |

| Endpoint (HTTP, uncached, idle server) | Before | After |
|---|---:|---:|
| `GET /stores/{id}/reports/dashboard` (30 days) | 72 ms | 17 ms |
| `GET …/reports/sales-trend` (a full year) | 58 ms | 50 ms |
| `GET …/reports/top-products` | 20 ms | 9 ms |
| `GET …/reports/slow-movers` | 168 ms | 15 ms |
| `GET …/reports/stock-valuation` | 7 ms | 7 ms |
| `GET /reports/stores` | 37 ms | 5 ms |

A cache hit is ~5 ms (median under load, below).

Tried and dropped: adding `id` to the `INCLUDE` list made every scan index-only (`Heap Fetches: 0`), but
the slow-movers plan switched to a parallel hash join and went from 8 to 21–31 ms. A full-year trend is still
50 ms: the time goes into the per-line cost lookup (allocations → batches) for 13k orders, which the cache absorbs.

## Load test: checkout + stock list + dashboard together (Week 7)

`docs/perf/k6-load.js` (k6 in Docker) runs three scenarios at once against the MG Road store of the scaled
dataset above: **checkouts** ramping to 150/s (1–3 lines, skewed towards best sellers, cash), the **stock list**
at 30/s (search, sort, paging) and the **dashboard** report at 10/s. `docs/perf/load-test.sh` restores the
database from a snapshot before every run: each run adds thousands of orders to "today", which made every
following run's reports heavier, and the first comparisons got slower run after run for that reason alone.
Same machine as above, 30 s ramp + 30 s hold, Hikari pool 10 unless stated.

### What the first run found

With the first cache version (generation bumped on every `stock.changed`), at 150 checkouts/s:
checkout p95 **625 ms**, dashboard p95 **1.04 s**, stock list p95 548 ms, 48 dropped iterations. Prometheus
showed why: a **14% cache hit ratio** and up to **96 requests waiting for one of the 10 connections**.
`pg_stat_activity` mid-run had 9–12 of the 10 connections running the dashboard's report query:

1. Every sale evicted the store's reports, so under steady selling the dashboard was recomputed on
   nearly every request.
2. After each eviction, every dashboard request in flight recomputed at once (a cache stampede), and
   each took seconds because they were all fighting over the pool, so they piled up. Checkouts and the
   stock list then waited for connections behind them.

### Fixes (`ReportCache`)

- **Batched eviction:** a stock change only marks the store dirty (`SADD`); every 2 s the dirty stores'
  generations are bumped together. A busy store's reports go stale at most every 2 s.
- **Stale-while-revalidate:** a stale entry is recomputed by the one request that wins a Redis lock
  (`SET NX`, 30 s); the others get the previous result at once with `X-Cache: STALE`.
- **Bulkhead:** at most 3 reports computed at once per instance (`app.reports.max-concurrent`), so they can
  never hold the whole pool; past a 10 s wait → `503 REPORTS_BUSY` with `Retry-After`.

### Results at 150 checkouts/s (fresh snapshot each run)

| Configuration | Checkout p95 | Checkout p99 | Dashboard p95 | Stock list p95 | Dropped | Cache hit |
|---|---:|---:|---:|---:|---:|---:|
| No cache, no bulkhead | 354 ms | 657 ms | 570 ms | 261 ms | 24 | n/a |
| No cache, bulkhead 3 | 155 ms | 641 ms | 349 ms | 136 ms | 23 | n/a |
| **Cache (batched + SWR) + bulkhead 3** | **83 ms** | **148 ms** | **58 ms** | **31 ms** | **0** | **93%** (559 hit / 30 miss / 11 stale) |

No errors in any run, no `CONCURRENT_UPDATE` retries (the conditional reservation, Week 4).

### How far one store goes: 300 checkouts/s, and the pool size

| Pool | Requests/s served | Checkout p95 | Dropped iterations |
|---:|---:|---:|---:|
| 10 | 258 | 627 ms | 142 |
| 20 | 204 | 2.03 s | 3,121 |

Around 200+ checkouts/s **for one store** the system saturates: every payment of a store takes the same
invoice-counter row lock (gapless GST numbering) and the best sellers' stock rows, so those transactions run
one after another whatever the pool size. A bigger pool only adds waiters (more lock queuing and
context switching for a database on the same 10-core machine), and throughput falls. **The pool stays at 10.**
A real counter does a few bills a minute; the limit is per store, and different stores don't share these locks.
