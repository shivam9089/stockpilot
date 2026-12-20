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
