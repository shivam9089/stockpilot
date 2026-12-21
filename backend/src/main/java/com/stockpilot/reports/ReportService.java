package com.stockpilot.reports;

import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.reports.ReportDtos.CategoryValue;
import com.stockpilot.reports.ReportDtos.Dashboard;
import com.stockpilot.reports.ReportDtos.Kpis;
import com.stockpilot.reports.ReportDtos.Range;
import com.stockpilot.reports.ReportDtos.SalesTrend;
import com.stockpilot.reports.ReportDtos.SlowMover;
import com.stockpilot.reports.ReportDtos.SlowMovers;
import com.stockpilot.reports.ReportDtos.StockValuation;
import com.stockpilot.reports.ReportDtos.StoreComparison;
import com.stockpilot.reports.ReportDtos.StorePerformance;
import com.stockpilot.reports.ReportDtos.TopProduct;
import com.stockpilot.reports.ReportDtos.TopProducts;
import com.stockpilot.reports.ReportDtos.TrendPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports are plain SQL over the transactional tables: aggregates and window functions in
 * Postgres, rows mapped straight to DTOs. Native SQL is not tenant-filtered, so every query
 * names org_id itself. Days are calendar days in the organization's timezone.
 *
 * <p>Revenue = orders that were paid (PAID, PARTIALLY_RETURNED, RETURNED), net of refunds, on
 * the day of payment: a refund lowers the day the sale was made, not the day of the refund.
 * Gross profit = taxable value of the units kept − their batch cost (from the FEFO allocations).
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    /** Must match the predicate of the partial index ix_sales_orders_store_paid (V7) for it to be used. */
    private static final String SOLD = "('PAID', 'PARTIALLY_RETURNED', 'RETURNED')";
    static final int LAST_SOLD_LOOKBACK_DAYS = 365;

    /** Paid orders of one store in [start, end), and their lines with net units, revenue and cost. */
    private static final String PAID_LINES = """
            paid as (
              select o.id, o.paid_at, o.grand_total - o.refunded_total as net
              from sales_orders o
              where o.org_id = :org and o.store_id = :store and o.status in %s
                and o.paid_at >= :start and o.paid_at < :end
            ),
            lines as (
              select l.order_id, l.variant_id, l.qty - l.qty_returned as units,
                     l.line_total - l.refunded_amount as net,
                     l.taxable_value * (l.qty - l.qty_returned) / l.qty
                       - coalesce((select sum((a.qty - a.qty_returned) * b.cost_price)
                                   from sales_line_allocations a join batches b on b.id = a.batch_id
                                   where a.line_id = l.id), 0) as profit
              from sales_order_lines l join paid p on p.id = l.order_id
            )
            """.formatted(SOLD);

    private final NamedParameterJdbcTemplate jdbc;
    private final OrgClock clock;

    public ReportService(NamedParameterJdbcTemplate jdbc, OrgClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public LocalDate today() {
        return clock.today();
    }

    private MapSqlParameterSource params(long storeId, LocalDate from, LocalDate to) {
        ZoneId zone = clock.zone();
        return new MapSqlParameterSource()
                .addValue("org", TenantContext.current())
                .addValue("store", storeId)
                .addValue("tz", zone.getId())
                .addValue("from", from)
                .addValue("to", to)
                .addValue("start", at(from, zone))
                .addValue("end", at(to.plusDays(1), zone));
    }

    private static OffsetDateTime at(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    // ---- sales trend ------------------------------------------------------------------------

    public SalesTrend salesTrend(long storeId, LocalDate from, LocalDate to) {
        return new SalesTrend(new Range(from, to), trend(storeId, from, to));
    }

    /**
     * One row per day, days without sales included (generate_series). The moving average looks
     * 6 days back, so the scan starts 6 days before {@code from} and those days are cut afterwards.
     */
    private List<TrendPoint> trend(long storeId, LocalDate from, LocalDate to) {
        LocalDate warmup = from.minusDays(6);
        var p = params(storeId, warmup, to).addValue("from", from).addValue("warmup", warmup);
        return jdbc.query("with " + PAID_LINES + """
                , by_day as (
                  select (p.paid_at at time zone :tz)::date as day, count(*) as orders, sum(p.net) as net
                  from paid p group by 1
                ),
                line_day as (
                  select (p.paid_at at time zone :tz)::date as day, sum(l.units) as units, sum(l.profit) as profit
                  from lines l join paid p on p.id = l.order_id group by 1
                ),
                series as (
                  select d.day, coalesce(b.orders, 0) as orders, coalesce(ld.units, 0) as units,
                         coalesce(b.net, 0) as net, round(coalesce(ld.profit, 0), 2) as profit,
                         round(avg(coalesce(b.net, 0)) over (order by d.day rows between 6 preceding and current row), 2) as avg7
                  from (select cast(g as date) as day
                        from generate_series(cast(:warmup as date), cast(:to as date), interval '1 day') g) d
                  left join by_day b on b.day = d.day
                  left join line_day ld on ld.day = d.day
                )
                select * from series where day >= :from order by day
                """, p, (rs, i) -> new TrendPoint(rs.getObject("day", LocalDate.class), rs.getLong("orders"),
                rs.getLong("units"), money(rs, "net"), money(rs, "profit"), money(rs, "avg7")));
    }

    // ---- top products (with ABC classes) ----------------------------------------------------

    public TopProducts topProducts(long storeId, LocalDate from, LocalDate to, int limit) {
        var p = params(storeId, from, to).addValue("limit", limit);
        long[] itemsSold = {0};
        List<TopProduct> rows = jdbc.query("with " + PAID_LINES + """
                , agg as (
                  select variant_id, sum(units) as units, sum(net) as net, sum(profit) as profit
                  from lines group by variant_id having sum(units) > 0
                ),
                ranked as (
                  select a.*,
                         rank() over (order by net desc) as rnk,
                         row_number() over (order by net desc, variant_id) as pos,
                         100 * net / nullif(sum(net) over (), 0) as share,
                         100 * sum(net) over (order by net desc, variant_id rows unbounded preceding)
                             / nullif(sum(net) over (), 0) as cum,
                         count(*) over () as items
                  from agg a
                )
                select r.*, v.sku, pr.name as product_name, v.name as variant_name
                from ranked r join product_variants v on v.id = r.variant_id join products pr on pr.id = v.product_id
                where r.pos <= :limit
                order by r.pos
                """, p, (rs, i) -> {
            itemsSold[0] = rs.getLong("items");
            BigDecimal share = pct(rs, "share"), cum = pct(rs, "cum");
            // An item is A if it starts inside the first 80% of revenue (so a single big seller is A, not C).
            BigDecimal before = cum.subtract(share);
            String abc = before.compareTo(BigDecimal.valueOf(80)) < 0 ? "A"
                    : before.compareTo(BigDecimal.valueOf(95)) < 0 ? "B" : "C";
            return new TopProduct(rs.getInt("rnk"), rs.getLong("variant_id"), rs.getString("sku"),
                    rs.getString("product_name"), rs.getString("variant_name"), rs.getLong("units"),
                    money(rs, "net"), money(rs, "profit"), share, cum, abc);
        });
        return new TopProducts(new Range(from, to), itemsSold[0], rows);
    }

    // ---- slow movers / dead stock -----------------------------------------------------------

    /**
     * Items on hand here whose stock would last at least {@code minCoverDays} at the rate they
     * sold over the last {@code windowDays} (or that didn't sell at all), most money tied up first.
     * "Last sold" looks back {@value #LAST_SOLD_LOOKBACK_DAYS} days (or the window, if longer): an
     * all-time lookup read every sales line the store ever had (docs/PERFORMANCE.md).
     */
    public SlowMovers slowMovers(long storeId, int windowDays, int minCoverDays, int limit) {
        LocalDate today = clock.today();
        var p = params(storeId, today.minusDays(windowDays - 1L), today)
                .addValue("days", windowDays).addValue("minCover", minCoverDays).addValue("limit", limit)
                .addValue("lookback", at(today.minusDays(Math.max(LAST_SOLD_LOOKBACK_DAYS, windowDays) - 1L), clock.zone()));
        BigDecimal[] total = {BigDecimal.ZERO.setScale(2)};
        List<SlowMover> rows = jdbc.query("""
                with stock as (
                  select l.variant_id, l.on_hand from stock_levels l
                  where l.org_id = :org and l.store_id = :store and l.on_hand > 0
                ),
                sold as (
                  select l.variant_id,
                         coalesce(sum(l.qty - l.qty_returned) filter (where o.paid_at >= :start), 0) as units,
                         max(o.paid_at) as last_sold
                  from sales_order_lines l join sales_orders o on o.id = l.order_id
                  where o.org_id = :org and o.store_id = :store and o.status in %s
                    and o.paid_at >= :lookback and o.paid_at < :end
                    and l.variant_id in (select variant_id from stock)
                  group by l.variant_id
                ),
                valued as (
                  select b.variant_id, sum(b.qty_on_hand * b.cost_price) as value
                  from batches b where b.org_id = :org and b.store_id = :store and b.qty_on_hand > 0
                  group by b.variant_id
                ),
                candidates as (
                  select s.variant_id, s.on_hand, coalesce(so.units, 0) as units, so.last_sold,
                         coalesce(va.value, 0) as value,
                         case when coalesce(so.units, 0) > 0 then round(s.on_hand * cast(:days as numeric) / so.units, 1) end as cover
                  from stock s left join sold so on so.variant_id = s.variant_id
                  left join valued va on va.variant_id = s.variant_id
                )
                select c.*, sum(c.value) over () as total, v.sku, pr.name as product_name, v.name as variant_name
                from candidates c join product_variants v on v.id = c.variant_id join products pr on pr.id = v.product_id
                where c.cover is null or c.cover >= :minCover
                order by c.value desc, c.variant_id
                limit :limit
                """.formatted(SOLD), p, (rs, i) -> {
            total[0] = money(rs, "total");
            Timestamp last = rs.getTimestamp("last_sold");
            return new SlowMover(rs.getLong("variant_id"), rs.getString("sku"), rs.getString("product_name"),
                    rs.getString("variant_name"), rs.getInt("on_hand"), rs.getLong("units"),
                    rs.getBigDecimal("cover"), money(rs, "value"), last == null ? null : last.toInstant());
        });
        return new SlowMovers(windowDays, minCoverDays, total[0], rows);
    }

    // ---- stock valuation by category --------------------------------------------------------

    /** Batches on hand at their own cost; sub-categories roll up into their parent. */
    public StockValuation stockValuation(long storeId) {
        var p = params(storeId, clock.today(), clock.today()).addValue("today", clock.today());
        List<CategoryValue> rows = jdbc.query("""
                select c.id as category_id, coalesce(c.name, 'Uncategorised') as category,
                       sum(b.qty_on_hand) as units,
                       sum(b.qty_on_hand * b.cost_price) as cost,
                       sum(b.qty_on_hand * v.sell_price) as retail,
                       coalesce(sum(b.qty_on_hand * b.cost_price) filter (where b.expiry_date < :today), 0) as expired,
                       100 * sum(b.qty_on_hand * b.cost_price)
                           / nullif(sum(sum(b.qty_on_hand * b.cost_price)) over (), 0) as share
                from batches b
                join product_variants v on v.id = b.variant_id
                join products pr on pr.id = v.product_id
                left join categories c0 on c0.id = pr.category_id
                left join categories c on c.id = coalesce(c0.parent_id, c0.id)
                where b.org_id = :org and b.store_id = :store and b.qty_on_hand > 0
                group by c.id, c.name
                order by cost desc, category
                """, p, (rs, i) -> new CategoryValue((Long) rs.getObject("category_id", Long.class),
                rs.getString("category"), rs.getLong("units"), money(rs, "cost"), money(rs, "retail"),
                money(rs, "expired"), pct(rs, "share")));
        BigDecimal cost = rows.stream().map(CategoryValue::costValue).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        BigDecimal retail = rows.stream().map(CategoryValue::retailValue).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return new StockValuation(cost, retail, rows);
    }

    // ---- store comparison (whole organization) ----------------------------------------------

    /** Every active store ranked by net sales, against the same number of days just before. */
    public StoreComparison storeComparison(LocalDate from, LocalDate to) {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        ZoneId zone = clock.zone();
        var p = new MapSqlParameterSource().addValue("org", TenantContext.current())
                .addValue("prevStart", at(from.minusDays(days), zone))
                .addValue("start", at(from, zone)).addValue("end", at(to.plusDays(1), zone));
        List<StorePerformance> rows = jdbc.query("""
                with s as (
                  select st.id, st.code, st.name,
                         count(o.id) filter (where o.paid_at >= :start) as orders,
                         coalesce(sum(o.grand_total - o.refunded_total) filter (where o.paid_at >= :start), 0) as net,
                         coalesce(sum(o.grand_total - o.refunded_total) filter (where o.paid_at < :start), 0) as prev
                  from stores st
                  left join sales_orders o on o.store_id = st.id and o.org_id = :org and o.status in %s
                       and o.paid_at >= :prevStart and o.paid_at < :end
                  where st.org_id = :org and st.active
                  group by st.id, st.code, st.name
                )
                select s.*, rank() over (order by net desc) as rnk,
                       net / nullif(orders, 0) as basket,
                       100 * net / nullif(sum(net) over (), 0) as share,
                       100 * (net - prev) / nullif(prev, 0) as growth
                from s order by rnk, name
                """.formatted(SOLD), p, (rs, i) -> new StorePerformance(rs.getInt("rnk"), rs.getLong("id"),
                rs.getString("code"), rs.getString("name"), rs.getLong("orders"), money(rs, "net"),
                money(rs, "basket"), pct(rs, "share"), money(rs, "prev"), pctOrNull(rs, "growth")));
        return new StoreComparison(new Range(from, to), rows);
    }

    // ---- dashboard --------------------------------------------------------------------------

    /** The dashboard in one call: KPIs over the last {@code days} days (ending today), the daily trend, top 5. */
    public Dashboard dashboard(long storeId, int days) {
        LocalDate to = clock.today(), from = to.minusDays(days - 1L);
        List<TrendPoint> trend = trend(storeId, from, to);
        var prev = params(storeId, from.minusDays(days), from.minusDays(1));
        BigDecimal previous = jdbc.queryForObject("with " + PAID_LINES + " select coalesce(sum(net), 0) from paid",
                prev, BigDecimal.class);

        BigDecimal net = sum(trend, TrendPoint::netSales), profit = sum(trend, TrendPoint::grossProfit);
        long orders = trend.stream().mapToLong(TrendPoint::orders).sum();
        // Margin on revenue before tax: profit is computed on taxable value.
        BigDecimal taxable = jdbc.queryForObject("with " + PAID_LINES
                + " select coalesce(sum(l.taxable_value * (l.qty - l.qty_returned) / l.qty), 0)"
                + " from sales_order_lines l join paid p on p.id = l.order_id", params(storeId, from, to), BigDecimal.class);
        TrendPoint today = trend.getLast();
        Kpis kpis = new Kpis(net, scale(previous), growth(net, previous), orders,
                orders == 0 ? scale(BigDecimal.ZERO) : net.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP),
                profit, taxable.signum() == 0 ? null : profit.multiply(BigDecimal.valueOf(100)).divide(taxable, 1, RoundingMode.HALF_UP),
                today.netSales(), today.orders());
        return new Dashboard(new Range(from, to), kpis, trend, topProducts(storeId, from, to, 5).items());
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static BigDecimal sum(List<TrendPoint> points, java.util.function.Function<TrendPoint, BigDecimal> f) {
        return points.stream().map(f).reduce(scale(BigDecimal.ZERO), BigDecimal::add);
    }

    private static BigDecimal growth(BigDecimal now, BigDecimal before) {
        if (before == null || before.signum() == 0) return null;
        return now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(ResultSet rs, String col) throws SQLException {
        return scale(rs.getBigDecimal(col));
    }

    private static BigDecimal pct(ResultSet rs, String col) throws SQLException {
        BigDecimal v = rs.getBigDecimal(col);
        return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal pctOrNull(ResultSet rs, String col) throws SQLException {
        BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : v.setScale(1, RoundingMode.HALF_UP);
    }
}
