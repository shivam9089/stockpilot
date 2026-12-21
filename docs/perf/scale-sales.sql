-- Local performance testing only. Multiplies the demo org's seeded sales into the past, so the
-- report queries run against years of history instead of 60 days:
--   docker compose exec -T postgres psql -U stockpilot -d stockpilot -v copies=120 < docs/perf/scale-sales.sql
-- Copy k is the seeded history shifted back k × 60 days, with ids offset by k × 10,000,000 (real
-- rows stay far below that) and no invoice number or idempotency key (both are unique per store).
-- Undo: reseed (--app.seed.reset=true), or delete orders with id >= 10000000.
\set ON_ERROR_STOP on
\if :{?copies}
\else
  \set copies 120
\endif

begin;
create temp table base_orders as
  select o.* from sales_orders o join users u on u.org_id = o.org_id
  where u.email = 'owner@stockpilot.demo' and o.id < 10000000;
create temp table base_lines as select l.* from sales_order_lines l where l.order_id in (select id from base_orders);
create temp table base_allocs as select a.* from sales_line_allocations a where a.line_id in (select id from base_lines);

insert into sales_orders (id, org_id, store_id, status, invoice_no, customer_name, customer_phone, customer_gstin,
        place_of_supply, interstate, subtotal, discount_total, cgst_total, sgst_total, igst_total, tax_total,
        items_total, round_off, grand_total, amount_tendered, change_due, refunded_total, idempotency_key,
        request_hash, reserved_at, paid_at, cancelled_at, cancel_reason, version, created_at, updated_at,
        created_by, updated_by)
select o.id + k * 10000000, o.org_id, o.store_id, o.status, null, o.customer_name, o.customer_phone, o.customer_gstin,
       o.place_of_supply, o.interstate, o.subtotal, o.discount_total, o.cgst_total, o.sgst_total, o.igst_total,
       o.tax_total, o.items_total, o.round_off, o.grand_total, o.amount_tendered, o.change_due, o.refunded_total,
       null, o.request_hash, o.reserved_at - k * interval '60 days', o.paid_at - k * interval '60 days',
       o.cancelled_at, o.cancel_reason, o.version, o.created_at - k * interval '60 days',
       o.updated_at - k * interval '60 days', o.created_by, o.updated_by
from base_orders o cross join generate_series(1, :copies) k;

insert into sales_order_lines (id, org_id, order_id, line_no, variant_id, sku, product_name, variant_name, hsn_code,
        qty, qty_returned, mrp, unit_price, discount, gst_rate, taxable_value, cgst, sgst, igst, line_total,
        refunded_amount)
select l.id + k * 10000000, l.org_id, l.order_id + k * 10000000, l.line_no, l.variant_id, l.sku, l.product_name,
       l.variant_name, l.hsn_code, l.qty, l.qty_returned, l.mrp, l.unit_price, l.discount, l.gst_rate,
       l.taxable_value, l.cgst, l.sgst, l.igst, l.line_total, l.refunded_amount
from base_lines l cross join generate_series(1, :copies) k;

insert into sales_line_allocations (id, org_id, line_id, batch_id, qty, qty_returned)
select a.id + k * 10000000, a.org_id, a.line_id + k * 10000000, a.batch_id, a.qty, a.qty_returned
from base_allocs a cross join generate_series(1, :copies) k;
commit;

analyze sales_orders;
analyze sales_order_lines;
analyze sales_line_allocations;
select (select count(*) from sales_orders) as orders, (select count(*) from sales_order_lines) as lines,
       (select count(*) from sales_line_allocations) as allocations;
