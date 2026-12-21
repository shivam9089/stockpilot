-- EXPLAIN ANALYZE of the report queries' hot parts, demo org MG Road (store 12 locally), last 30 days.
-- docker compose exec -T postgres psql -U stockpilot -d stockpilot -v store=12 < docs/perf/explain-reports.sql
\if :{?store}
\else
  \set store 12
\endif
select org_id as org from stores where id = :store \gset
\echo '== 1. trend: paid orders of a store in a date range, with line profit'
explain (analyze, buffers, costs off, summary on)
with paid as (
  select o.id, o.paid_at, o.grand_total - o.refunded_total as net from sales_orders o
  where o.org_id = :org and o.store_id = :store and o.status in ('PAID','PARTIALLY_RETURNED','RETURNED')
    and o.paid_at >= now() - interval '36 days' and o.paid_at < now()
), lines as (
  select l.order_id, l.qty - l.qty_returned as units,
         l.taxable_value * (l.qty - l.qty_returned) / l.qty
           - coalesce((select sum((a.qty - a.qty_returned) * b.cost_price) from sales_line_allocations a
                       join batches b on b.id = a.batch_id where a.line_id = l.id), 0) as profit
  from sales_order_lines l join paid p on p.id = l.order_id
)
select (p.paid_at at time zone 'Asia/Kolkata')::date, sum(l.units), sum(l.profit)
from lines l join paid p on p.id = l.order_id group by 1;

\echo '== 2. store comparison: every store, this period and the previous one'
explain (analyze, buffers, costs off, summary on)
select st.id, count(o.id), sum(o.grand_total - o.refunded_total)
from stores st left join sales_orders o on o.store_id = st.id and o.org_id = :org
  and o.status in ('PAID','PARTIALLY_RETURNED','RETURNED')
  and o.paid_at >= now() - interval '60 days' and o.paid_at < now()
where st.org_id = :org and st.active group by st.id;

\echo '== 3. slow movers: sales per stocked item, last year (last sold) + window'
explain (analyze, buffers, costs off, summary on)
select l.variant_id,
       coalesce(sum(l.qty - l.qty_returned) filter (where o.paid_at >= now() - interval '60 days'), 0),
       max(o.paid_at)
from sales_order_lines l join sales_orders o on o.id = l.order_id
where o.org_id = :org and o.store_id = :store and o.status in ('PAID','PARTIALLY_RETURNED','RETURNED')
  and o.paid_at >= now() - interval '365 days' and o.paid_at < now()
  and l.variant_id in (select variant_id from stock_levels where org_id = :org and store_id = :store and on_hand > 0)
group by l.variant_id;
