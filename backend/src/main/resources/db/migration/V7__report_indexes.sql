-- Week 7: indexes found with EXPLAIN ANALYZE on ~370k orders (docs/PERFORMANCE.md, "Reports").
-- Every sales report reads "paid orders of a store in a time range". Without this, the trend,
-- dashboard and store comparison seq-scanned sales_orders (the comparison once per store).
-- Partial: only sold orders, with the same IN list the report queries use (otherwise the planner
-- can't use it). Adding id to INCLUDE made the scans index-only, but the slow-movers plan then
-- switched to a parallel hash join and got slower (8 → 25 ms), so it's left out.
CREATE INDEX ix_sales_orders_store_paid ON sales_orders (store_id, paid_at)
    INCLUDE (org_id, grand_total, refunded_total)
    WHERE status IN ('PAID', 'PARTIALLY_RETURNED', 'RETURNED');
